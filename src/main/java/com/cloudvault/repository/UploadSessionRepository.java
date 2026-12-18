package com.cloudvault.repository;

import com.cloudvault.model.UploadSession;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface UploadSessionRepository extends JpaRepository<UploadSession, String> {

    Optional<UploadSession> findBySessionIdAndOwnerUsername(String sessionId, String ownerUsername);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM UploadSession u WHERE u.sessionId = :sessionId AND u.ownerUsername = :ownerUsername")
    Optional<UploadSession> findWithLockBySessionIdAndOwnerUsername(
            @Param("sessionId") String sessionId,
            @Param("ownerUsername") String ownerUsername);

    List<UploadSession> findAllByExpiresAtBeforeAndStatus(
            Instant cutoff, UploadSession.Status status);
}
