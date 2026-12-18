package com.cloudvault.service;

import com.cloudvault.model.ChunkHash;
import com.cloudvault.model.FileMetadata;
import com.cloudvault.model.UploadSession;
import com.cloudvault.model.User;
import com.cloudvault.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class StorageIntegrationTest {

    @MockitoBean(name = "deepSeekChatModel")
    private ChatModel deepSeekChatModel;

    @Autowired private FileService fileService;
    @Autowired private DeduplicationService deduplicationService;
    @Autowired private ResumableUploadService resumableUploadService;
    @Autowired private ShareService shareService;
    @Autowired private MinioService minioService;
    @Autowired private UserRepository userRepository;
    @Autowired private FileRepository fileRepository;
    @Autowired private ChunkHashRepository chunkHashRepository;
    @Autowired private FileChunkMapRepository fileChunkMapRepository;
    @Autowired private UploadSessionRepository uploadSessionRepository;

    private String ownerName;
    private String otherName;
    private User owner;
    private User other;
    private final List<Long> createdFileIds = Collections.synchronizedList(new ArrayList<>());
    private final List<String> createdSessionIds = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        ownerName = "it_owner_" + suffix;
        otherName = "it_other_" + suffix;
        owner = userRepository.save(User.builder().username(ownerName).password("pw").role("ROLE_USER").build());
        other = userRepository.save(User.builder().username(otherName).password("pw").role("ROLE_USER").build());
    }

    @AfterEach
    void tearDown() {
        for (Long fid : createdFileIds) {
            try {
                if (fileRepository.existsById(fid)) {
                    fileService.deleteFile(fid, ownerName);
                }
            } catch (Exception ignored) {
            }
        }
        for (String sid : createdSessionIds) {
            uploadSessionRepository.findById(sid).ifPresent(uploadSessionRepository::delete);
        }
        userRepository.findByUsername(ownerName).ifPresent(userRepository::delete);
        userRepository.findByUsername(otherName).ifPresent(userRepository::delete);
    }

    private byte[] deterministicBytes(int len, long seed) {
        byte[] b = new byte[len];
        new Random(seed).nextBytes(b);
        return b;
    }

    @Test
    void repeatedIdenticalChunksInsideOneFileDeduplicateAndStreamCorrectly() throws Exception {
        byte[] block = deterministicBytes(FileService.CHUNK_SIZE, 101L);
        String blockHash = deduplicationService.sha256Hex(block);
        byte[] full = new byte[FileService.CHUNK_SIZE * 3];
        System.arraycopy(block, 0, full, 0, block.length);
        System.arraycopy(block, 0, full, block.length, block.length);
        System.arraycopy(block, 0, full, block.length * 2, block.length);

        MockMultipartFile mf = new MockMultipartFile("file", "repeat.bin", "application/octet-stream", full);
        FileMetadata saved = fileService.uploadFile(mf, ownerName);
        createdFileIds.add(saved.getId());

        ChunkHash ch = chunkHashRepository.findByChunkHash(blockHash).orElseThrow();
        assertEquals(3, ch.getReferenceCount());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FileService.DownloadPlan plan = fileService.prepareDownload(saved.getId(), ownerName);
        fileService.streamChunks(plan.chunks(), out);
        assertArrayEquals(full, out.toByteArray());
    }

    @Test
    void concurrentDuplicateUploadsMaintainExactReferenceCount() throws Exception {
        byte[] payload = deterministicBytes(512 * 1024, 202L);
        String hash = deduplicationService.sha256Hex(payload);
        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<FileMetadata>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                MockMultipartFile mf = new MockMultipartFile("file", "dup_" + idx + ".bin", "application/octet-stream", payload);
                return fileService.uploadFile(mf, ownerName);
            }));
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        go.countDown();

        for (Future<FileMetadata> f : futures) {
            FileMetadata fm = f.get(30, TimeUnit.SECONDS);
            createdFileIds.add(fm.getId());
        }
        pool.shutdown();

        ChunkHash ch = chunkHashRepository.findByChunkHash(hash).orElseThrow();
        assertEquals(threads, ch.getReferenceCount());
    }

    @Test
    void concurrentResumableChunksRetriesConflictsAndRecovery() throws Exception {
        int totalSize = FileService.CHUNK_SIZE * 2 + 12345;
        byte[] full = deterministicBytes(totalSize, 303L);
        byte[] c0 = Arrays.copyOfRange(full, 0, FileService.CHUNK_SIZE);
        byte[] c1 = Arrays.copyOfRange(full, FileService.CHUNK_SIZE, FileService.CHUNK_SIZE * 2);
        byte[] c2 = Arrays.copyOfRange(full, FileService.CHUNK_SIZE * 2, totalSize);

        UploadSession session = resumableUploadService.initSession("res.bin", "application/octet-stream", totalSize, ownerName);
        createdSessionIds.add(session.getSessionId());

        // Incomplete upload must NOT be visible in user's file list
        assertTrue(fileService.getUserFiles(ownerName).isEmpty());

        // Upload chunks 0 and 1 concurrently
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Future<?> f0 = pool.submit(() -> { resumableUploadService.uploadChunk(session.getSessionId(), 0, c0, ownerName); return null; });
        Future<?> f1 = pool.submit(() -> { resumableUploadService.uploadChunk(session.getSessionId(), 1, c1, ownerName); return null; });
        f0.get(20, TimeUnit.SECONDS);
        f1.get(20, TimeUnit.SECONDS);
        pool.shutdown();

        // Idempotent retry of chunk 0 must NOT increment refCount
        String h0 = deduplicationService.sha256Hex(c0);
        int refBefore = chunkHashRepository.findByChunkHash(h0).orElseThrow().getReferenceCount();
        resumableUploadService.uploadChunk(session.getSessionId(), 0, c0, ownerName);
        assertEquals(refBefore, chunkHashRepository.findByChunkHash(h0).orElseThrow().getReferenceCount());

        // Conflicting payload for chunk 0 must throw ChunkConflictException
        byte[] badC0 = c0.clone();
        badC0[0] ^= 0xFF;
        assertThrows(ResumableUploadService.ChunkConflictException.class,
                () -> resumableUploadService.uploadChunk(session.getSessionId(), 0, badC0, ownerName));

        // Invalid index and size must throw IllegalArgumentException
        assertThrows(IllegalArgumentException.class,
                () -> resumableUploadService.uploadChunk(session.getSessionId(), 99, c0, ownerName));
        assertThrows(IllegalArgumentException.class,
                () -> resumableUploadService.uploadChunk(session.getSessionId(), 2, c0, ownerName));

        // Interrupted recovery: check status -> upload remaining chunk 2 -> commit
        ResumableUploadService.UploadSessionStatus status = resumableUploadService.getStatus(session.getSessionId(), ownerName);
        assertEquals(Set.of(0, 1), status.uploadedChunks());
        resumableUploadService.uploadChunk(session.getSessionId(), 2, c2, ownerName);

        FileMetadata committed = resumableUploadService.commitSession(session.getSessionId(), ownerName);
        createdFileIds.add(committed.getId());
        // Idempotent second commit
        FileMetadata committed2 = resumableUploadService.commitSession(session.getSessionId(), ownerName);
        assertEquals(committed.getId(), committed2.getId());
        assertEquals(1, fileService.getUserFiles(ownerName).size());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        fileService.streamChunks(fileService.prepareDownload(committed.getId(), ownerName).chunks(), out);
        assertArrayEquals(full, out.toByteArray());
    }

    @Test
    void deleteOneOfTwoSharedFilesAndDeleteAfterSharePreserveSharedChunks() throws Exception {
        byte[] payload = deterministicBytes(256 * 1024, 404L);
        String hash = deduplicationService.sha256Hex(payload);

        FileMetadata f1 = fileService.uploadFile(new MockMultipartFile("file", "f1.bin", "application/octet-stream", payload), ownerName);
        createdFileIds.add(f1.getId());
        FileMetadata f2 = fileService.uploadFile(new MockMultipartFile("file", "f2.bin", "application/octet-stream", payload), ownerName);
        createdFileIds.add(f2.getId());

        String shareUrl = shareService.createShareLink(f1.getId(), ownerName, 5, null);
        String shareToken = shareUrl.substring(shareUrl.lastIndexOf('/') + 1);

        // Unauthorized access checks
        assertThrows(SecurityException.class, () -> fileService.prepareDownload(f1.getId(), otherName));
        assertThrows(SecurityException.class, () -> fileService.deleteFile(f1.getId(), otherName));

        // Delete f1 (has share link + shares chunk with f2) -> must succeed without FK 500
        fileService.deleteFile(f1.getId(), ownerName);
        assertThrows(RuntimeException.class, () -> shareService.resolveToken(shareToken, null));

        // Shared chunk must still exist with refCount=1 and f2 must download intact
        ChunkHash ch = chunkHashRepository.findByChunkHash(hash).orElseThrow();
        assertEquals(1, ch.getReferenceCount());
        byte[] f2Data = fileService.downloadFile(f2.getId(), ownerName);
        assertArrayEquals(payload, f2Data);

        // Delete f2 -> ChunkHash and MinIO object removed
        fileService.deleteFile(f2.getId(), ownerName);
        assertTrue(chunkHashRepository.findByChunkHash(hash).isEmpty());
        assertThrows(Exception.class, () -> minioService.getAtKey(ch.getMinioObjectKey()));
    }
}
