package com.cloudvault.repository;

import com.cloudvault.model.ChunkHash;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ChunkHashRepository extends JpaRepository<ChunkHash, Long> {

    Optional<ChunkHash> findByChunkHash(String chunkHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM ChunkHash c WHERE c.chunkHash = :chunkHash")
    Optional<ChunkHash> findWithLockByChunkHash(@Param("chunkHash") String chunkHash);

    @Modifying
    @Query("UPDATE ChunkHash c SET c.referenceCount = c.referenceCount + 1 WHERE c.chunkHash = :chunkHash")
    int incrementReferenceCount(@Param("chunkHash") String chunkHash);

    @Modifying
    @Query(value = """
            INSERT INTO chunk_hashes (chunk_hash, minio_object_key, reference_count)
            VALUES (:chunkHash, :minioObjectKey, 1)
            ON CONFLICT (chunk_hash)
            DO UPDATE SET reference_count = chunk_hashes.reference_count + 1
            """, nativeQuery = true)
    void upsertIncrement(@Param("chunkHash") String chunkHash, @Param("minioObjectKey") String minioObjectKey);
}
