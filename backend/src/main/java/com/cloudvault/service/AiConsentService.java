package com.cloudvault.service;

import com.cloudvault.entity.AiConsent;
import com.cloudvault.model.FileMetadata;
import com.cloudvault.repository.AiConsentRepository;
import com.cloudvault.repository.FileRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
public class AiConsentService {

    public static final String CURRENT_PROVIDER = "groq";
    public static final String CURRENT_PURPOSE = "document_intelligence_v1";
    public static final String PROVIDER_RETENTION_SUMMARY =
            "Selected document excerpts are sent over HTTPS to Groq for inference. Free-tier API requests may be subject to provider retention unless Zero Data Retention is explicitly enabled on the Groq account.";

    public record PrivacyStatus(
            Long fileId,
            boolean aiPrivateMode,
            boolean piiRedactionEnabled,
            boolean consentGranted,
            String provider,
            String model,
            String purpose,
            String providerRetentionSummary
    ) {}

    public record AuthorizedAiSettings(boolean piiRedactionEnabled) {}

    private final FileService fileService;
    private final FileRepository fileRepository;
    private final AiConsentRepository aiConsentRepository;
    private final String modelName;

    public AiConsentService(
            FileService fileService,
            FileRepository fileRepository,
            AiConsentRepository aiConsentRepository,
            @Value("${app.ai.model:${spring.ai.openai.chat.options.model:openai/gpt-oss-20b}}") String modelName) {
        this.fileService = fileService;
        this.fileRepository = fileRepository;
        this.aiConsentRepository = aiConsentRepository;
        this.modelName = (modelName == null || modelName.isBlank()) ? "openai/gpt-oss-20b" : modelName.trim();
    }

    public PrivacyStatus getPrivacyStatus(Long fileId, String username) {
        fileService.verifyOwnership(fileId, username);
        FileMetadata metadata = fileService.getFileMetadata(fileId);
        boolean granted = aiConsentRepository
                .findByFileIdAndUsernameAndProviderAndPurpose(fileId, username, CURRENT_PROVIDER, CURRENT_PURPOSE)
                .map(AiConsent::isGranted)
                .orElse(false);

        return new PrivacyStatus(
                fileId,
                metadata.isAiPrivateMode(),
                metadata.isPiiRedactionEnabled(),
                granted,
                CURRENT_PROVIDER,
                modelName,
                CURRENT_PURPOSE,
                PROVIDER_RETENTION_SUMMARY
        );
    }

    @Transactional
    public PrivacyStatus updatePrivacySettings(
            Long fileId,
            String username,
            Boolean aiPrivateMode,
            Boolean piiRedactionEnabled,
            Boolean grantConsent) {
        fileService.verifyOwnership(fileId, username);
        FileMetadata metadata = fileService.getFileMetadata(fileId);

        if (aiPrivateMode != null) {
            metadata.setAiPrivateMode(aiPrivateMode);
        }
        if (piiRedactionEnabled != null) {
            metadata.setPiiRedactionEnabled(piiRedactionEnabled);
        }
        fileRepository.save(metadata);

        if (grantConsent != null) {
            AiConsent consent = aiConsentRepository
                    .findByFileIdAndUsernameAndProviderAndPurpose(fileId, username, CURRENT_PROVIDER, CURRENT_PURPOSE)
                    .orElseGet(() -> AiConsent.builder()
                            .fileId(fileId)
                            .username(username)
                            .provider(CURRENT_PROVIDER)
                            .purpose(CURRENT_PURPOSE)
                            .build());
            consent.setGranted(grantConsent);
            consent.setUpdatedAt(LocalDateTime.now());
            aiConsentRepository.save(consent);
        }

        return getPrivacyStatus(fileId, username);
    }

    public AuthorizedAiSettings requireAiAuthorized(Long fileId, String username) {
        fileService.verifyOwnership(fileId, username);
        FileMetadata metadata = fileService.getFileMetadata(fileId);

        if (metadata.isAiPrivateMode()) {
            throw new AiPrivacyException(
                    "AI_PRIVATE_MODE",
                    "This file is in Private Mode. Enable Document AI in privacy settings to allow external processing."
            );
        }

        boolean granted = aiConsentRepository
                .findByFileIdAndUsernameAndProviderAndPurpose(fileId, username, CURRENT_PROVIDER, CURRENT_PURPOSE)
                .map(AiConsent::isGranted)
                .orElse(false);

        if (!granted) {
            throw new AiPrivacyException(
                    "AI_CONSENT_REQUIRED",
                    "Explicit consent is required before sending document excerpts to Groq."
            );
        }

        return new AuthorizedAiSettings(metadata.isPiiRedactionEnabled());
    }
}
