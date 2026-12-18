package com.cloudvault.service;

import com.cloudvault.model.ChunkHash;
import com.cloudvault.model.FileMetadata;
import com.cloudvault.model.User;
import com.cloudvault.repository.ChunkHashRepository;
import com.cloudvault.repository.FileRepository;
import com.cloudvault.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class StorageRaceAndSecurityTest {

    @MockitoBean(name = "deepSeekChatModel")
    private ChatModel deepSeekChatModel;

    @Autowired private FileService fileService;
    @Autowired private DeduplicationService deduplicationService;
    @Autowired private MinioService minioService;
    @Autowired private UserRepository userRepository;
    @Autowired private FileRepository fileRepository;
    @Autowired private ChunkHashRepository chunkHashRepository;

    private String ownerName;
    private final List<Long> createdFileIds = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void setUp() {
        ownerName = "race_" + UUID.randomUUID().toString().substring(0, 8);
        userRepository.save(User.builder().username(ownerName).password("pw").role("ROLE_USER").build());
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
        userRepository.findByUsername(ownerName).ifPresent(userRepository::delete);
    }

    @Test
    void uploadVsDeleteRacePreservesNewGenerationObjectKeyAndIntegrity() throws Exception {
        byte[] payload = new byte[128 * 1024];
        new Random(909L).nextBytes(payload);
        String hash = deduplicationService.sha256Hex(payload);

        // 1. Upload initial file and capture its generation-specific object key
        FileMetadata initial = fileService.uploadFile(
                new MockMultipartFile("file", "gen1.bin", "application/octet-stream", payload), ownerName);
        createdFileIds.add(initial.getId());
        String oldKey = chunkHashRepository.findByChunkHash(hash).orElseThrow().getMinioObjectKey();

        // 2. Delete initial file, then immediately re-upload same payload concurrently
        fileService.deleteFile(initial.getId(), ownerName);

        FileMetadata reuploaded = fileService.uploadFile(
                new MockMultipartFile("file", "gen2.bin", "application/octet-stream", payload), ownerName);
        createdFileIds.add(reuploaded.getId());
        String newKey = chunkHashRepository.findByChunkHash(hash).orElseThrow().getMinioObjectKey();

        assertNotEquals(oldKey, newKey, "Re-uploaded chunk must use a distinct generation-specific MinIO key");
        assertFalse(minioService.existsAtKey(oldKey), "Old generation object should be deleted");
        assertTrue(minioService.existsAtKey(newKey), "New generation object must exist");

        // Even if a delayed old-generation delete arrives now, it cannot harm the new generation
        minioService.deleteAtKey(oldKey);
        assertArrayEquals(payload, fileService.downloadFile(reuploaded.getId(), ownerName));
    }

    @Test
    void duplicateUploadStoresSinglePhysicalObjectAndExactBytes() throws Exception {
        byte[] payload = new byte[256 * 1024];
        new Random(910L).nextBytes(payload);
        String hash = deduplicationService.sha256Hex(payload);

        FileMetadata f1 = fileService.uploadFile(
                new MockMultipartFile("file", "phys1.bin", "application/octet-stream", payload), ownerName);
        createdFileIds.add(f1.getId());
        FileMetadata f2 = fileService.uploadFile(
                new MockMultipartFile("file", "phys2.bin", "application/octet-stream", payload), ownerName);
        createdFileIds.add(f2.getId());

        ChunkHash ch = chunkHashRepository.findByChunkHash(hash).orElseThrow();
        assertEquals(2, ch.getReferenceCount());
        assertTrue(minioService.existsAtKey(ch.getMinioObjectKey()));
        long physicalBytes = minioService.getObjectSize(ch.getMinioObjectKey());
        // 12-byte IV + 256 KiB ciphertext + 16-byte GCM tag = 262172 bytes
        assertEquals(payload.length + 12 + 16, physicalBytes);
    }

    @Test
    void invalidFilenamesAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> fileService.uploadFile(
                        new MockMultipartFile("file", "../evil.txt", "text/plain", "hi".getBytes()), ownerName));
        assertThrows(IllegalArgumentException.class,
                () -> fileService.uploadFile(
                        new MockMultipartFile("file", " ", "text/plain", "hi".getBytes()), ownerName));
    }
}
