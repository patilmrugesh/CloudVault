package com.cloudvault.service;

import com.cloudvault.model.FileChunkMap;
import com.cloudvault.model.FileMetadata;
import com.cloudvault.model.UploadSession;
import com.cloudvault.model.User;
import com.cloudvault.repository.FileChunkMapRepository;
import com.cloudvault.repository.FileRepository;
import com.cloudvault.repository.UploadSessionRepository;
import com.cloudvault.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ResumableUploadService {

    public static final int CHUNK_SIZE_BYTES = 2 * 1024 * 1024; // 2 MiB
    private static final long SESSION_TTL_HOURS = 48;

    private final UploadSessionRepository uploadSessionRepository;
    private final FileRepository fileRepository;
    private final FileChunkMapRepository fileChunkMapRepository;
    private final UserRepository userRepository;
    private final EncryptionService encryptionService;
    private final DeduplicationService deduplicationService;
    private final FileService fileService;

    public static class ChunkConflictException extends IllegalStateException {
        public ChunkConflictException(String message) {
            super(message);
        }
    }

    @Transactional
    public UploadSession initSession(String filename, String contentType,
                                     long totalSize, String username) throws Exception {
        FileService.validateFileName(filename);
        User owner = userRepository.findByUsername(username)
                .orElseThrow(() -> new RuntimeException("User not found: " + username));
        fileService.checkQuota(owner, totalSize);

        int totalChunks = (int) Math.ceil((double) totalSize / CHUNK_SIZE_BYTES);
        if (totalChunks < 1) {
            totalChunks = 1;
        }

        String sessionId = UUID.randomUUID().toString().replace("-", "");
        String encryptionKey = encryptionService.generateKey();
        Instant now = Instant.now();

        UploadSession session = UploadSession.builder()
                .sessionId(sessionId)
                .filename(filename)
                .contentType(contentType)
                .totalSize(totalSize)
                .totalChunks(totalChunks)
                .ownerUsername(username)
                .encryptionKey(encryptionKey)
                .createdAt(now)
                .expiresAt(now.plus(SESSION_TTL_HOURS, ChronoUnit.HOURS))
                .build();

        uploadSessionRepository.save(session);
        log.info("Upload session {} created for user={}, chunks={}", sessionId, username, totalChunks);
        return session;
    }

    @Transactional
    public void uploadChunk(String sessionId, int chunkIndex,
                            byte[] data, String username) throws Exception {
        UploadSession session = getLockedSessionForUser(sessionId, username);

        if (session.getStatus() != UploadSession.Status.IN_PROGRESS) {
            throw new IllegalStateException("Session " + sessionId + " is not in progress (status=" + session.getStatus() + ")");
        }

        if (Instant.now().isAfter(session.getExpiresAt())) {
            session.setStatus(UploadSession.Status.EXPIRED);
            uploadSessionRepository.save(session);
            throw new IllegalStateException("Upload session has expired. Please start a new upload.");
        }

        if (chunkIndex < 0 || chunkIndex >= session.getTotalChunks()) {
            throw new IllegalArgumentException("chunkIndex " + chunkIndex + " out of range [0, " + session.getTotalChunks() + ")");
        }

        long expectedSize = (chunkIndex == session.getTotalChunks() - 1)
                ? session.getTotalSize() - (long) chunkIndex * CHUNK_SIZE_BYTES
                : CHUNK_SIZE_BYTES;
        if (data == null || data.length != expectedSize) {
            throw new IllegalArgumentException(
                    "Invalid chunk size for chunkIndex=" + chunkIndex +
                            ": expected " + expectedSize + " bytes, got " + (data == null ? 0 : data.length));
        }

        if (session.getUploadedChunkSet().contains(chunkIndex)) {
            String incomingHash = deduplicationService.sha256Hex(data);
            FileChunkMap existing = fileChunkMapRepository
                    .findByFileIdAndChunkIndex(session.getFinalFileId(), chunkIndex)
                    .orElseThrow(() -> new IllegalStateException(
                            "Missing chunk map for uploaded chunkIndex=" + chunkIndex));

            if (!existing.getChunkHash().equals(incomingHash)) {
                throw new ChunkConflictException(
                        "Conflicting payload for already-uploaded chunkIndex=" + chunkIndex);
            }
            log.debug("Idempotent retry for chunk {} in session {}, skipping", chunkIndex, sessionId);
            return;
        }

        FileMetadata placeholder = getOrCreatePlaceholder(session);
        deduplicationService.storeChunk(data, placeholder, chunkIndex);

        session.markChunkUploaded(chunkIndex);
        uploadSessionRepository.save(session);

        log.debug("Session {} chunk {}/{} uploaded", sessionId, chunkIndex + 1, session.getTotalChunks());
    }

    @Transactional(readOnly = true)
    public UploadSessionStatus getStatus(String sessionId, String username) {
        UploadSession session = getSessionForUser(sessionId, username);
        return new UploadSessionStatus(
                session.getSessionId(),
                session.getTotalChunks(),
                session.getUploadedChunkSet(),
                session.getStatus().name(),
                session.getExpiresAt()
        );
    }

    @Transactional
    public FileMetadata commitSession(String sessionId, String username) {
        UploadSession session = getLockedSessionForUser(sessionId, username);

        if (session.getStatus() == UploadSession.Status.COMMITTED) {
            return fileRepository.findById(session.getFinalFileId())
                    .orElseThrow(() -> new RuntimeException("Committed file missing from DB"));
        }

        if (session.getStatus() == UploadSession.Status.EXPIRED) {
            throw new IllegalStateException("Upload session has expired.");
        }

        if (!session.isComplete()) {
            Set<Integer> uploaded = session.getUploadedChunkSet();
            int missing = session.getTotalChunks() - uploaded.size();
            throw new IllegalStateException(
                    "Cannot commit: " + missing + " chunk(s) still missing. " +
                            "Call /status to see which indices are needed.");
        }

        FileMetadata file = fileRepository.findById(session.getFinalFileId())
                .orElseThrow(() -> new RuntimeException("Placeholder FileMetadata not found"));

        file.setTotalChunks(session.getTotalChunks());
        FileMetadata saved = fileRepository.save(file);

        session.setStatus(UploadSession.Status.COMMITTED);
        uploadSessionRepository.save(session);

        log.info("Session {} committed -> fileId={}", sessionId, saved.getId());
        return saved;
    }

    @Scheduled(fixedDelay = 3_600_000)
    @Transactional
    public void expireOldSessions() {
        List<UploadSession> stale = uploadSessionRepository
                .findAllByExpiresAtBeforeAndStatus(Instant.now(), UploadSession.Status.IN_PROGRESS);
        for (UploadSession s : stale) {
            s.setStatus(UploadSession.Status.EXPIRED);
        }
        if (!stale.isEmpty()) {
            uploadSessionRepository.saveAll(stale);
            log.info("Expired {} stale upload sessions", stale.size());
        }
    }

    private UploadSession getSessionForUser(String sessionId, String username) {
        return uploadSessionRepository
                .findBySessionIdAndOwnerUsername(sessionId, username)
                .orElseThrow(() -> new SecurityException(
                        "Upload session not found or does not belong to this user"));
    }

    private UploadSession getLockedSessionForUser(String sessionId, String username) {
        return uploadSessionRepository
                .findWithLockBySessionIdAndOwnerUsername(sessionId, username)
                .orElseThrow(() -> new SecurityException(
                        "Upload session not found or does not belong to this user"));
    }

    private FileMetadata getOrCreatePlaceholder(UploadSession session) {
        if (session.getFinalFileId() != null) {
            return fileRepository.findById(session.getFinalFileId())
                    .orElseThrow(() -> new RuntimeException("Placeholder FileMetadata missing"));
        }

        User owner = userRepository.findByUsername(session.getOwnerUsername())
                .orElseThrow(() -> new RuntimeException("User not found: " + session.getOwnerUsername()));

        FileMetadata placeholder = FileMetadata.builder()
                .fileName(session.getFilename())
                .contentType(session.getContentType())
                .fileSize(session.getTotalSize())
                .encryptionKey(session.getEncryptionKey())
                .owner(owner)
                .build();

        FileMetadata saved = fileRepository.save(placeholder);
        session.setFinalFileId(saved.getId());
        uploadSessionRepository.save(session);
        return saved;
    }

    public record UploadSessionStatus(
            String sessionId,
            int totalChunks,
            Set<Integer> uploadedChunks,
            String status,
            Instant expiresAt
    ) {}
}
