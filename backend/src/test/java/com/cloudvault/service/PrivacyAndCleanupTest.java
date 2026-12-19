package com.cloudvault.service;

import com.cloudvault.entity.AiConsent;
import com.cloudvault.model.FileMetadata;
import com.cloudvault.model.User;
import com.cloudvault.repository.AiConsentRepository;
import com.cloudvault.repository.AiHistoryRepository;
import com.cloudvault.repository.FileChunkMapRepository;
import com.cloudvault.repository.FileRepository;
import com.cloudvault.repository.ShareTokenRepository;
import com.cloudvault.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PrivacyAndCleanupTest {

    @Test
    void piiRedactionMasksSensitivePatternsWhilePreservingMeaning() {
        PiiRedactionService redactor = new PiiRedactionService();
        String input = "[Source: Page 1]\nContact alice.smith@example.com or +1-555-234-5678.\n"
                + "SSN: 123-45-6789, PAN: ABCDE1234F, Card: 4111 1111 1111 1111.\n"
                + "Retention period is 365 days.";

        String redacted = redactor.redact(input);
        assertFalse(redacted.contains("alice.smith@example.com"));
        assertFalse(redacted.contains("555-234-5678"));
        assertFalse(redacted.contains("123-45-6789"));
        assertFalse(redacted.contains("ABCDE1234F"));
        assertFalse(redacted.contains("4111 1111 1111 1111"));
        assertTrue(redacted.contains("[REDACTED_EMAIL]"));
        assertTrue(redacted.contains("[REDACTED_PHONE]"));
        assertTrue(redacted.contains("[REDACTED_GOV_ID]"));
        assertTrue(redacted.contains("[REDACTED_CARD]"));
        assertTrue(redacted.contains("[Source: Page 1]"));
        assertTrue(redacted.contains("365 days"));
    }

    @Test
    void consentAndPrivateModeAreEnforcedAndRevocable() {
        FileService fileService = mock(FileService.class);
        FileRepository fileRepository = mock(FileRepository.class);
        AiConsentRepository consentRepository = mock(AiConsentRepository.class);

        User alice = new User();
        alice.setUsername("alice");
        FileMetadata meta = FileMetadata.builder()
                .id(10L)
                .fileName("contract.pdf")
                .encryptionKey("k")
                .owner(alice)
                .build();

        when(fileService.getFileMetadata(10L)).thenReturn(meta);
        doNothing().when(fileService).verifyOwnership(10L, "alice");
        doThrow(new SecurityException("Access denied")).when(fileService).verifyOwnership(10L, "bob");

        AiConsentService service = new AiConsentService(
                fileService, fileRepository, consentRepository, "openai/gpt-oss-20b");

        // 1. New file defaults to Private Mode
        assertTrue(meta.isAiPrivateMode());
        AiPrivacyException ex1 = assertThrows(AiPrivacyException.class,
                () -> service.requireAiAuthorized(10L, "alice"));
        assertEquals("AI_PRIVATE_MODE", ex1.getCode());

        // 2. Disable Private Mode, still missing consent
        meta.setAiPrivateMode(false);
        when(consentRepository.findByFileIdAndUsernameAndProviderAndPurpose(
                10L, "alice", AiConsentService.CURRENT_PROVIDER, AiConsentService.CURRENT_PURPOSE))
                .thenReturn(Optional.empty());

        AiPrivacyException ex2 = assertThrows(AiPrivacyException.class,
                () -> service.requireAiAuthorized(10L, "alice"));
        assertEquals("AI_CONSENT_REQUIRED", ex2.getCode());

        // 3. Grant consent -> authorized with PII redaction enabled
        AiConsent granted = AiConsent.builder()
                .fileId(10L).username("alice")
                .provider(AiConsentService.CURRENT_PROVIDER)
                .purpose(AiConsentService.CURRENT_PURPOSE)
                .granted(true)
                .build();
        when(consentRepository.findByFileIdAndUsernameAndProviderAndPurpose(
                10L, "alice", AiConsentService.CURRENT_PROVIDER, AiConsentService.CURRENT_PURPOSE))
                .thenReturn(Optional.of(granted));

        assertTrue(service.requireAiAuthorized(10L, "alice").piiRedactionEnabled());

        // 4. Revoke consent -> blocked again
        granted.setGranted(false);
        assertThrows(AiPrivacyException.class, () -> service.requireAiAuthorized(10L, "alice"));

        // 5. Cross-user access -> rejected
        assertThrows(SecurityException.class, () -> service.requireAiAuthorized(10L, "bob"));
    }

    @Test
    void deleteFileCleansUpDerivedTextChunksHistoryAndConsents() throws Exception {
        FileRepository fileRepository = mock(FileRepository.class);
        ShareTokenRepository shareTokenRepository = mock(ShareTokenRepository.class);
        DeduplicationService deduplicationService = mock(DeduplicationService.class);
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        AiHistoryRepository aiHistoryRepository = mock(AiHistoryRepository.class);
        AiConsentRepository aiConsentRepository = mock(AiConsentRepository.class);

        User alice = new User();
        alice.setUsername("alice");
        FileMetadata meta = FileMetadata.builder()
                .id(42L)
                .fileName("secret.pdf")
                .encryptionKey("k")
                .owner(alice)
                .build();
        when(fileRepository.findById(42L)).thenReturn(Optional.of(meta));

        FileService fileService = new FileService(
                fileRepository,
                mock(UserRepository.class),
                mock(FileChunkMapRepository.class),
                shareTokenRepository,
                mock(EncryptionService.class),
                deduplicationService,
                2, 2, 16, 4, 2, 52428800L, 262144000L
        );
        ReflectionTestUtils.setField(fileService, "jdbcTemplate", jdbcTemplate);
        ReflectionTestUtils.setField(fileService, "aiHistoryRepository", aiHistoryRepository);
        ReflectionTestUtils.setField(fileService, "aiConsentRepository", aiConsentRepository);

        fileService.deleteFile(42L, "alice");

        verify(jdbcTemplate).update("DELETE FROM cloudvault_text_chunks WHERE file_id = ?", "42");
        verify(aiHistoryRepository).deleteByFileId(42L);
        verify(aiConsentRepository).deleteByFileId(42L);
        verify(shareTokenRepository).deleteByFile(meta);
        verify(deduplicationService).deleteChunksForFile(meta);
        verify(fileRepository).delete(meta);
    }
}
