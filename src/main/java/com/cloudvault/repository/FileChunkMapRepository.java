package com.cloudvault.repository;

import com.cloudvault.model.FileChunkMap;
import com.cloudvault.model.FileMetadata;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface FileChunkMapRepository extends JpaRepository<FileChunkMap, Long> {

    interface ChunkLocationProjection {
        int getChunkIndex();
        String getChunkHash();
        String getMinioObjectKey();
    }

    List<FileChunkMap> findByFileOrderByChunkIndexAsc(FileMetadata file);

    Optional<FileChunkMap> findByFileIdAndChunkIndex(Long fileId, int chunkIndex);

    @Query("""
           SELECT m.chunkIndex AS chunkIndex,
                  m.chunkHash AS chunkHash,
                  c.minioObjectKey AS minioObjectKey
           FROM FileChunkMap m
           JOIN ChunkHash c ON c.chunkHash = m.chunkHash
           WHERE m.file.id = :fileId
           ORDER BY m.chunkIndex ASC
           """)
    List<ChunkLocationProjection> findOrderedChunkLocations(@Param("fileId") Long fileId);

    void deleteByFile(FileMetadata file);
}
