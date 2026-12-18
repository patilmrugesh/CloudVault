package com.cloudvault.repository;

import com.cloudvault.model.FileMetadata;
import com.cloudvault.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;

public interface FileRepository extends JpaRepository<FileMetadata, Long> {
    List<FileMetadata> findByOwner(User owner);

    List<FileMetadata> findByOwnerAndTotalChunksIsNotNull(User owner);

    @Query("SELECT COALESCE(SUM(f.fileSize), 0) FROM FileMetadata f WHERE f.owner = :owner")
    long sumFileSizeByOwner(@Param("owner") User owner);
}