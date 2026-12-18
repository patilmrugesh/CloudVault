package com.cloudvault.service;

import com.cloudvault.model.ChunkHash;
import com.cloudvault.model.FileChunkMap;
import com.cloudvault.model.FileMetadata;
import com.cloudvault.repository.ChunkHashRepository;
import com.cloudvault.repository.FileChunkMapRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.security.MessageDigest;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeduplicationService {

    private final ChunkHashRepository chunkHashRepository;
    private final FileChunkMapRepository fileChunkMapRepository;
    private final MinioService minioService;
    private final EncryptionService encryptionService;

    @Value("${app.dedup-key}")
    private String dedupEncryptionKey;

    @Transactional
    public void storeChunk(byte[] plaintext, FileMetadata file, int chunkIndex) throws Exception {
        String hash = sha256Hex(plaintext);
        log.debug("Chunk {} hash={}", chunkIndex, hash);

        int updated = chunkHashRepository.incrementReferenceCount(hash);
        if (updated == 0) {
            // Generation-specific object key prevents afterCommit deletions of a previous
            // generation from ever deleting a newly uploaded object with the same hash.
            String minioKey = "dedup/" + hash + "/" + UUID.randomUUID();
            byte[] encrypted = encryptionService.encrypt(plaintext, dedupEncryptionKey);
            minioService.storeAtKey(encrypted, minioKey);
            chunkHashRepository.upsertIncrement(hash, minioKey);
            log.debug("Stored/upserted chunk at {}", minioKey);
        } else {
            // Verify physical object exists; if a stale DB row points to a missing object,
            // heal it using the plaintext we already have in hand.
            chunkHashRepository.findByChunkHash(hash).ifPresent(record -> {
                if (!minioService.existsAtKey(record.getMinioObjectKey())) {
                    try {
                        byte[] encrypted = encryptionService.encrypt(plaintext, dedupEncryptionKey);
                        minioService.storeAtKey(encrypted, record.getMinioObjectKey());
                        log.warn("Self-healed missing MinIO object for hash={} at {}", hash, record.getMinioObjectKey());
                    } catch (Exception e) {
                        throw new RuntimeException("Failed to heal missing chunk object " + record.getMinioObjectKey(), e);
                    }
                }
            });
            log.debug("Dedup hit on chunk {} (hash={})", chunkIndex, hash);
        }

        FileChunkMap mapping = FileChunkMap.builder()
                .file(file)
                .chunkIndex(chunkIndex)
                .chunkHash(hash)
                .build();
        fileChunkMapRepository.save(mapping);
    }

    public byte[] retrieveDecryptedChunkByKey(String minioObjectKey) throws Exception {
        byte[] encrypted;
        try {
            encrypted = minioService.getAtKey(minioObjectKey);
        } catch (io.minio.errors.ErrorResponseException e) {
            if ("NoSuchKey".equals(e.errorResponse().code())) {
                throw new IllegalStateException("Missing encrypted chunk object in storage: " + minioObjectKey, e);
            }
            throw e;
        }
        return encryptionService.decrypt(encrypted, dedupEncryptionKey);
    }

    public byte[] retrieveChunk(FileMetadata file, int chunkIndex) throws Exception {
        FileChunkMap mapping = fileChunkMapRepository.findByFileIdAndChunkIndex(file.getId(), chunkIndex)
                .orElseThrow(() -> new RuntimeException(
                        "No chunk mapping found for fileId=" + file.getId() + " index=" + chunkIndex));

        ChunkHash chunkHashRecord = chunkHashRepository.findByChunkHash(mapping.getChunkHash())
                .orElseThrow(() -> new RuntimeException(
                        "ChunkHash record missing for hash=" + mapping.getChunkHash()));

        return retrieveDecryptedChunkByKey(chunkHashRecord.getMinioObjectKey());
    }

    @Transactional
    public void deleteChunksForFile(FileMetadata file) {
        List<FileChunkMap> mappings = fileChunkMapRepository.findByFileOrderByChunkIndexAsc(file);
        if (mappings.isEmpty()) {
            return;
        }

        // Count per-hash references in deterministic sorted order to avoid lock-order deadlocks
        Map<String, Integer> hashCounts = new TreeMap<>();
        for (FileChunkMap mapping : mappings) {
            hashCounts.merge(mapping.getChunkHash(), 1, Integer::sum);
        }

        fileChunkMapRepository.deleteByFile(file);
        fileChunkMapRepository.flush();

        List<String> keysToDeleteAfterCommit = new ArrayList<>();

        for (Map.Entry<String, Integer> entry : hashCounts.entrySet()) {
            String hash = entry.getKey();
            int decrement = entry.getValue();

            chunkHashRepository.findWithLockByChunkHash(hash).ifPresent(record -> {
                int newCount = record.getReferenceCount() - decrement;
                if (newCount <= 0) {
                    keysToDeleteAfterCommit.add(record.getMinioObjectKey());
                    chunkHashRepository.delete(record);
                } else {
                    record.setReferenceCount(newCount);
                    chunkHashRepository.save(record);
                }
            });
        }

        if (!keysToDeleteAfterCommit.isEmpty()) {
            Runnable cleanup = () -> {
                for (String key : keysToDeleteAfterCommit) {
                    try {
                        minioService.deleteAtKey(key);
                        log.debug("Deleted orphan chunk {}", key);
                    } catch (Exception e) {
                        // Safe orphan retention: never fail caller or risk referenced data
                        log.error("Failed to delete MinIO object {} (retained as safe orphan)", key, e);
                    }
                }
            };

            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        cleanup.run();
                    }
                });
            } else {
                cleanup.run();
            }
        }
    }

    public String sha256Hex(byte[] data) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] hash = digest.digest(data);
        return HexFormat.of().formatHex(hash);
    }
}
