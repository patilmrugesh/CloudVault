package com.cloudvault.service;

import com.cloudvault.model.AiIndexStatus;
import com.cloudvault.model.FileMetadata;
import com.cloudvault.model.User;
import com.cloudvault.repository.AiConsentRepository;
import com.cloudvault.repository.AiHistoryRepository;
import com.cloudvault.repository.FileChunkMapRepository;
import com.cloudvault.repository.FileChunkMapRepository.ChunkLocationProjection;
import com.cloudvault.repository.FileRepository;
import com.cloudvault.repository.ShareTokenRepository;
import com.cloudvault.repository.UserRepository;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@Slf4j
@Service
public class FileService {

    public static final int CHUNK_SIZE = 2 * 1024 * 1024;

    private final FileRepository fileRepository;
    private final UserRepository userRepository;
    private final FileChunkMapRepository fileChunkMapRepository;
    private final ShareTokenRepository shareTokenRepository;
    private final EncryptionService encryptionService;
    public final DeduplicationService deduplicationService;

    private final int maxInFlightUploadChunks;
    private final int downloadWindowSize;
    private final long maxFileSizeBytes;
    private final long maxUserStorageBytes;
    private final ThreadPoolExecutor uploadExecutor;
    private final ThreadPoolExecutor downloadExecutor;

    @Autowired
    public FileService(
            FileRepository fileRepository,
            UserRepository userRepository,
            FileChunkMapRepository fileChunkMapRepository,
            ShareTokenRepository shareTokenRepository,
            EncryptionService encryptionService,
            DeduplicationService deduplicationService,
            @Value("${app.storage.upload-workers:4}") int uploadWorkers,
            @Value("${app.storage.download-workers:4}") int downloadWorkers,
            @Value("${app.storage.queue-capacity:32}") int queueCapacity,
            @Value("${app.storage.max-inflight-upload-chunks:8}") int maxInFlightUploadChunks,
            @Value("${app.storage.download-window-size:4}") int downloadWindowSize,
            @Value("${app.limits.max-file-size-bytes:104857600}") long maxFileSizeBytes,
            @Value("${app.limits.max-user-storage-bytes:524288000}") long maxUserStorageBytes
    ) {
        this.fileRepository = fileRepository;
        this.userRepository = userRepository;
        this.fileChunkMapRepository = fileChunkMapRepository;
        this.shareTokenRepository = shareTokenRepository;
        this.encryptionService = encryptionService;
        this.deduplicationService = deduplicationService;
        this.maxInFlightUploadChunks = Math.max(1, maxInFlightUploadChunks);
        this.downloadWindowSize = Math.max(1, downloadWindowSize);
        this.maxFileSizeBytes = maxFileSizeBytes;
        this.maxUserStorageBytes = maxUserStorageBytes;

        this.uploadExecutor = buildBoundedExecutor("cv-upload-", Math.max(1, uploadWorkers), Math.max(4, queueCapacity));
        this.downloadExecutor = buildBoundedExecutor("cv-download-", Math.max(1, downloadWorkers), Math.max(4, queueCapacity));
    }

    private ThreadPoolExecutor buildBoundedExecutor(String prefix, int workers, int queueCapacity) {
        AtomicInteger threadNum = new AtomicInteger(1);
        ThreadFactory factory = r -> {
            Thread t = new Thread(r, prefix + threadNum.getAndIncrement());
            t.setDaemon(true);
            return t;
        };
        return new ThreadPoolExecutor(
                workers,
                workers,
                60L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(queueCapacity),
                factory,
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
    }

    @PreDestroy
    public void shutdownExecutor() {
        log.info("Shutting down FileService upload and download executors...");
        shutdownPool(uploadExecutor);
        shutdownPool(downloadExecutor);
    }

    private void shutdownPool(ExecutorService pool) {
        pool.shutdown();
        try {
            if (!pool.awaitTermination(30, TimeUnit.SECONDS)) {
                pool.shutdownNow();
            }
        } catch (InterruptedException e) {
            pool.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    public record DownloadPlan(FileMetadata metadata, List<ChunkLocationProjection> chunks) {}

    public FileMetadata getFileMetadata(Long id) {
        return fileRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("File not found with id: " + id));
    }

    public List<FileMetadata> getUserFiles(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new RuntimeException("User not found: " + username));
        return fileRepository.findByOwnerAndTotalChunksIsNotNull(user);
    }

    public void verifyOwnership(Long fileId, String username) {
        FileMetadata metadata = getFileMetadata(fileId);
        if (!metadata.getOwner().getUsername().equals(username)) {
            throw new SecurityException("Access denied: you do not own this file");
        }
    }

    public static void validateFileName(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("Filename is required");
        }
        if (fileName.length() > 255 || fileName.contains("..") || fileName.contains("/") || fileName.contains("\\")) {
            throw new IllegalArgumentException("Invalid filename");
        }
        for (int i = 0; i < fileName.length(); i++) {
            if (fileName.charAt(i) < 32) {
                throw new IllegalArgumentException("Invalid control character in filename");
            }
        }
    }

    public void checkQuota(User owner, long incomingBytes) {
        if (incomingBytes <= 0 || incomingBytes > maxFileSizeBytes) {
            throw new IllegalArgumentException("File size exceeds allowed limit of " + maxFileSizeBytes + " bytes");
        }
        long used = fileRepository.sumFileSizeByOwner(owner);
        if (used + incomingBytes > maxUserStorageBytes) {
            throw new IllegalStateException("Account storage quota exceeded (" + maxUserStorageBytes + " bytes)");
        }
    }

    public FileMetadata uploadFile(MultipartFile file, String username) throws Exception {
        validateFileName(file.getOriginalFilename());
        log.info("Starting Bounded Parallel Upload: {}", file.getOriginalFilename());

        User owner = userRepository.findByUsername(username)
                .orElseThrow(() -> new RuntimeException("User not found: " + username));
        checkQuota(owner, file.getSize());

        String fileKey = encryptionService.generateKey();

        FileMetadata metadata = FileMetadata.builder()
                .fileName(file.getOriginalFilename())
                .contentType(file.getContentType())
                .fileSize(file.getSize())
                .encryptionKey(fileKey)
                .owner(owner)
                .build();

        final FileMetadata savedMetadata = fileRepository.save(metadata);

        Semaphore inFlightPermits = new Semaphore(maxInFlightUploadChunks);
        AtomicReference<Exception> firstError = new AtomicReference<>(null);
        List<CompletableFuture<Void>> futures = new ArrayList<>();

        try (InputStream is = file.getInputStream()) {
            byte[] buffer = new byte[CHUNK_SIZE];
            int bytesRead;
            int chunkIndex = 0;

            while ((bytesRead = readFullyUpTo(is, buffer)) > 0) {
                if (firstError.get() != null) {
                    break;
                }

                inFlightPermits.acquire();
                final int index = chunkIndex;
                final byte[] chunkToProcess = (bytesRead == CHUNK_SIZE)
                        ? buffer.clone()
                        : Arrays.copyOf(buffer, bytesRead);

                CompletableFuture<Void> future = CompletableFuture.runAsync(() -> {
                    try {
                        if (firstError.get() != null) {
                            return;
                        }
                        deduplicationService.storeChunk(chunkToProcess, savedMetadata, index);
                    } catch (Exception e) {
                        firstError.compareAndSet(null, e);
                        throw new CompletionException("Failed to upload chunk " + index, e);
                    } finally {
                        inFlightPermits.release();
                    }
                }, uploadExecutor);

                futures.add(future);
                chunkIndex++;
            }

            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
            if (firstError.get() != null) {
                throw firstError.get();
            }

            savedMetadata.setTotalChunks(chunkIndex);
            return fileRepository.save(savedMetadata);
        } catch (Exception e) {
            Exception root = firstError.get() != null ? firstError.get() : e;
            try {
                deduplicationService.deleteChunksForFile(savedMetadata);
                fileRepository.delete(savedMetadata);
            } catch (Exception cleanupEx) {
                log.error("Failed to clean up partial upload for fileId={}", savedMetadata.getId(), cleanupEx);
            }
            throw root;
        }
    }

    /**
     * Reads up to buffer.length bytes from the stream, handling partial reads
     * from servlet/network streams so non-final chunks are full 2 MiB blocks.
     */
    private int readFullyUpTo(InputStream is, byte[] buffer) throws Exception {
        int totalRead = 0;
        while (totalRead < buffer.length) {
            int n = is.read(buffer, totalRead, buffer.length - totalRead);
            if (n == -1) {
                break;
            }
            totalRead += n;
        }
        return totalRead;
    }

    @Transactional(readOnly = true)
    public DownloadPlan prepareDownload(Long fileId, String username) {
        FileMetadata metadata = fileRepository.findById(fileId)
                .orElseThrow(() -> new RuntimeException("File not found with id: " + fileId));

        if (!metadata.getOwner().getUsername().equals(username)) {
            throw new SecurityException("Access denied: you do not own this file");
        }

        return buildValidatedPlan(metadata);
    }

    @Transactional(readOnly = true)
    public DownloadPlan prepareShareDownload(FileMetadata metadata) {
        return buildValidatedPlan(metadata);
    }

    private DownloadPlan buildValidatedPlan(FileMetadata metadata) {
        String encryptionKey = metadata.getEncryptionKey();
        Integer total = metadata.getTotalChunks();

        if (encryptionKey == null || encryptionKey.isBlank()) {
            throw new RuntimeException(
                    "Encryption key is missing for file id: " + metadata.getId() +
                            ". The database record may be corrupt.");
        }

        if (total == null || total <= 0) {
            throw new RuntimeException(
                    "File metadata is corrupt or incomplete: invalid chunk count for file id: " + metadata.getId());
        }

        List<ChunkLocationProjection> chunks = fileChunkMapRepository.findOrderedChunkLocations(metadata.getId());
        if (chunks.size() != total) {
            throw new RuntimeException(
                    "Chunk metadata mismatch for fileId=" + metadata.getId() +
                            ": expected " + total + ", found " + chunks.size());
        }

        return new DownloadPlan(metadata, chunks);
    }

    /**
     * Streams decrypted chunks in strict order using a bounded sliding window.
     * Never holds the full file in JVM heap and holds no DB connection open during streaming.
     */
    public void streamChunks(List<ChunkLocationProjection> chunks, OutputStream outputStream) throws Exception {
        int total = chunks.size();
        int window = Math.min(downloadWindowSize, total);
        @SuppressWarnings("unchecked")
        CompletableFuture<byte[]>[] inFlight = new CompletableFuture[total];

        try {
            for (int i = 0; i < window; i++) {
                inFlight[i] = submitChunkFetch(chunks.get(i));
            }

            for (int i = 0; i < total; i++) {
                int prefetchIdx = i + window;
                if (prefetchIdx < total) {
                    inFlight[prefetchIdx] = submitChunkFetch(chunks.get(prefetchIdx));
                }

                CompletableFuture<byte[]> current = inFlight[i];
                byte[] plaintext;
                try {
                    plaintext = current.get();
                } catch (ExecutionException ee) {
                    Throwable cause = ee.getCause();
                    if (cause instanceof Exception ex) {
                        throw ex;
                    }
                    throw new RuntimeException(cause);
                } finally {
                    inFlight[i] = null;
                }

                outputStream.write(plaintext);
            }
            outputStream.flush();
        } finally {
            for (int i = 0; i < total; i++) {
                CompletableFuture<byte[]> f = inFlight[i];
                if (f != null && !f.isDone()) {
                    f.cancel(true);
                }
            }
        }
    }

    /**
     * Streams a byte range [rangeStart, rangeEnd] across encrypted 2 MiB chunks,
     * keeping JVM heap bounded to a single decrypted chunk at a time.
     */
    public void streamChunkRange(
            List<ChunkLocationProjection> chunks,
            long rangeStart,
            long rangeEnd,
            OutputStream outputStream) throws Exception {
        int firstChunk = (int) (rangeStart / CHUNK_SIZE);
        int lastChunk = (int) (rangeEnd / CHUNK_SIZE);

        for (int i = firstChunk; i <= lastChunk && i < chunks.size(); i++) {
            byte[] plaintext = deduplicationService.retrieveDecryptedChunkByKey(
                    chunks.get(i).getMinioObjectKey());
            long chunkGlobalStart = (long) i * CHUNK_SIZE;
            int offsetInChunk = (int) Math.max(0, rangeStart - chunkGlobalStart);
            int endInChunk = (int) Math.min(plaintext.length, (rangeEnd - chunkGlobalStart) + 1);
            if (endInChunk > offsetInChunk) {
                outputStream.write(plaintext, offsetInChunk, endInChunk - offsetInChunk);
            }
        }
        outputStream.flush();
    }

    private CompletableFuture<byte[]> submitChunkFetch(ChunkLocationProjection chunk) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return deduplicationService.retrieveDecryptedChunkByKey(chunk.getMinioObjectKey());
            } catch (Exception e) {
                throw new CompletionException("Failed to retrieve/decrypt chunk " + chunk.getChunkIndex(), e);
            }
        }, downloadExecutor);
    }

    public byte[] downloadFile(Long fileId, String username) throws Exception {
        DownloadPlan plan = prepareDownload(fileId, username);
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        streamChunks(plan.chunks(), outputStream);
        return outputStream.toByteArray();
    }

    @Autowired(required = false)
    private JdbcTemplate jdbcTemplate;

    @Autowired(required = false)
    private AiHistoryRepository aiHistoryRepository;

    @Autowired(required = false)
    private AiConsentRepository aiConsentRepository;

    @Transactional
    public void deleteFile(Long id, String username) throws Exception {
        FileMetadata metadata = fileRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("File not found with id: " + id));
        if (!metadata.getOwner().getUsername().equals(username)) {
            throw new SecurityException("Access denied: you do not own this file");
        }

        log.info("Deleting file id={}, owner={}", id, username);
        if (jdbcTemplate != null) {
            jdbcTemplate.update("DELETE FROM cloudvault_text_chunks WHERE file_id = ?", id.toString());
        }
        if (aiHistoryRepository != null) {
            aiHistoryRepository.deleteByFileId(id);
        }
        if (aiConsentRepository != null) {
            aiConsentRepository.deleteByFileId(id);
        }
        shareTokenRepository.deleteByFile(metadata);
        deduplicationService.deleteChunksForFile(metadata);
        fileRepository.delete(metadata);
        log.info("Deleted file id={} and associated derived data", id);
    }

    @Transactional
    public void updateAiIndexStatus(Long fileId, AiIndexStatus status) {
        FileMetadata metadata = fileRepository.findById(fileId)
                .orElseThrow(() -> new RuntimeException("File not found with id: " + fileId));
        metadata.setAiIndexStatus(status);
        fileRepository.save(metadata);
        log.info("AI index status updated: fileId={}, status={}", fileId, status);
    }
}
