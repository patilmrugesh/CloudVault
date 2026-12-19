package com.cloudvault.repository;

import com.cloudvault.entity.AiHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AiHistoryRepository extends JpaRepository<AiHistory,Long> {
    List<AiHistory> findByFileIdAndUsernameOrderByCreatedAtDesc(
            Long fieldId, String username
    );

    Optional<AiHistory> findFirstByFileIdAndUsernameAndActionOrderByCreatedAtDesc(
            Long fileId, String username, String action
    );

    void deleteByFileId(Long fileId);
}
