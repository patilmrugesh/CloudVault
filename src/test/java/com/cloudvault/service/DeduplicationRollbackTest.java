package com.cloudvault.service;

import com.cloudvault.model.FileMetadata;
import com.cloudvault.model.User;
import com.cloudvault.repository.ChunkHashRepository;
import com.cloudvault.repository.FileChunkMapRepository;
import com.cloudvault.repository.FileRepository;
import com.cloudvault.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

@SpringBootTest
@ActiveProfiles("test")
class DeduplicationRollbackTest {

    @MockitoBean(name = "deepSeekChatModel")
    private ChatModel deepSeekChatModel;

    @MockitoBean
    private MinioService minioService;

    @Autowired private DeduplicationService deduplicationService;
    @Autowired private UserRepository userRepository;
    @Autowired private FileRepository fileRepository;
    @Autowired private ChunkHashRepository chunkHashRepository;
    @Autowired private FileChunkMapRepository fileChunkMapRepository;

    @Test
    void storageFailureRollsBackDbMetadataCleanly() throws Exception {
        String uname = "rb_" + UUID.randomUUID().toString().substring(0, 8);
        User user = userRepository.save(User.builder().username(uname).password("pw").role("ROLE_USER").build());
        FileMetadata file = fileRepository.save(FileMetadata.builder()
                .fileName("fail.bin")
                .contentType("application/octet-stream")
                .fileSize(128L)
                .encryptionKey("dummyKey")
                .owner(user)
                .build());

        byte[] uniqueData = ("rollback-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
        String hash = deduplicationService.sha256Hex(uniqueData);

        doThrow(new RuntimeException("Simulated MinIO outage"))
                .when(minioService).storeAtKey(any(byte[].class), anyString());

        try {
            assertThrows(RuntimeException.class,
                    () -> deduplicationService.storeChunk(uniqueData, file, 0));

            assertTrue(chunkHashRepository.findByChunkHash(hash).isEmpty(),
                    "ChunkHash must not persist when object storage write fails");
            assertTrue(fileChunkMapRepository.findByFileOrderByChunkIndexAsc(file).isEmpty(),
                    "FileChunkMap must roll back when object storage write fails");
        } finally {
            fileRepository.delete(file);
            userRepository.delete(user);
        }
    }
}
