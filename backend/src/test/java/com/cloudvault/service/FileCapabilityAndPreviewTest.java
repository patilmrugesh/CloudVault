package com.cloudvault.service;

import com.cloudvault.repository.FileChunkMapRepository.ChunkLocationProjection;
import com.cloudvault.repository.FileRepository;
import com.cloudvault.repository.FileChunkMapRepository;
import com.cloudvault.repository.ShareTokenRepository;
import com.cloudvault.repository.UserRepository;
import com.cloudvault.service.FileCapabilityService.PreviewCategory;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FileCapabilityAndPreviewTest {

    @Test
    void fileCapabilitiesRejectBinaryMediaAndPreventActiveHtmlSvg() {
        assertTrue(FileCapabilityService.isAiSupported("application/pdf", "report.pdf"));
        assertTrue(FileCapabilityService.isAiSupported("text/plain", "notes.txt"));
        assertTrue(FileCapabilityService.isAiSupported("application/json", "config.json"));

        assertFalse(FileCapabilityService.isAiSupported("image/png", "photo.png"));
        assertFalse(FileCapabilityService.isAiSupported("image/jpeg", "photo.jpg"));
        assertFalse(FileCapabilityService.isAiSupported("video/mp4", "clip.mp4"));
        assertFalse(FileCapabilityService.isAiSupported("audio/mpeg", "track.mp3"));
        assertFalse(FileCapabilityService.isAiSupported("application/zip", "archive.zip"));
        assertFalse(FileCapabilityService.isAiSupported("text/html", "evil.html"));
        assertFalse(FileCapabilityService.isAiSupported("image/svg+xml", "xss.svg"));

        assertEquals(PreviewCategory.IMAGE, FileCapabilityService.resolvePreviewCategory("image/png", "a.png"));
        assertEquals("image/png", FileCapabilityService.resolveSafePreviewContentType("image/png", "a.png"));
        assertEquals("application/pdf", FileCapabilityService.resolveSafePreviewContentType("application/pdf", "a.pdf"));
        assertEquals("text/plain; charset=utf-8", FileCapabilityService.resolveSafePreviewContentType("text/html", "evil.html"));
        assertEquals("text/plain; charset=utf-8", FileCapabilityService.resolveSafePreviewContentType("image/svg+xml", "xss.svg"));
        assertNull(FileCapabilityService.resolveSafePreviewContentType("application/zip", "a.zip"));
    }

    @Test
    void streamChunkRangeSlicesAcrossChunkBoundary() throws Exception {
        DeduplicationService dedup = mock(DeduplicationService.class);
        byte[] chunk0 = new byte[FileService.CHUNK_SIZE];
        byte[] chunk1 = new byte[64];
        for (int i = 0; i < chunk0.length; i++) chunk0[i] = (byte) (i & 0xFF);
        for (int i = 0; i < chunk1.length; i++) chunk1[i] = (byte) ((i + 100) & 0xFF);

        when(dedup.retrieveDecryptedChunkByKey("k0")).thenReturn(chunk0);
        when(dedup.retrieveDecryptedChunkByKey("k1")).thenReturn(chunk1);

        ChunkLocationProjection p0 = mock(ChunkLocationProjection.class);
        when(p0.getMinioObjectKey()).thenReturn("k0");
        ChunkLocationProjection p1 = mock(ChunkLocationProjection.class);
        when(p1.getMinioObjectKey()).thenReturn("k1");

        FileService fs = new FileService(
                mock(FileRepository.class),
                mock(UserRepository.class),
                mock(FileChunkMapRepository.class),
                mock(ShareTokenRepository.class),
                mock(EncryptionService.class),
                dedup,
                2, 2, 16, 4, 2, 52428800L, 262144000L
        );

        long start = FileService.CHUNK_SIZE - 4L;
        long end = FileService.CHUNK_SIZE + 3L;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        fs.streamChunkRange(List.of(p0, p1), start, end, out);

        byte[] result = out.toByteArray();
        assertEquals(8, result.length);
        assertEquals(chunk0[FileService.CHUNK_SIZE - 4], result[0]);
        assertEquals(chunk0[FileService.CHUNK_SIZE - 1], result[3]);
        assertEquals(chunk1[0], result[4]);
        assertEquals(chunk1[3], result[7]);
    }
}
