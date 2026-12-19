package com.cloudvault.repository;

import com.cloudvault.entity.AiConsent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AiConsentRepository extends JpaRepository<AiConsent, Long> {
    Optional<AiConsent> findByFileIdAndUsernameAndProviderAndPurpose(
            Long fileId, String username, String provider, String purpose);

    void deleteByFileId(Long fileId);
}
