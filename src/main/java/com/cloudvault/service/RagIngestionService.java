
package com.cloudvault.service;

import com.cloudvault.model.AiIndexStatus;
import com.cloudvault.model.FileMetadata;
import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class RagIngestionService {

    private final JdbcTemplate jdbcTemplate;
    private final FileService fileService;
    private final DocumentExtractionService documentExtractionService;

    public RagIngestionService(
            JdbcTemplate jdbcTemplate,
            FileService fileService,
            DocumentExtractionService documentExtractionService) {
        this.jdbcTemplate = jdbcTemplate;
        this.fileService = fileService;
        this.documentExtractionService = documentExtractionService;
    }

    @PostConstruct
    public void initializeSearchTable() {
        jdbcTemplate.execute("""
            CREATE TABLE IF NOT EXISTS cloudvault_text_chunks (
                id BIGSERIAL PRIMARY KEY,
                file_id VARCHAR(255) NOT NULL,
                filename TEXT,
                chunk_index INTEGER NOT NULL,
                content TEXT NOT NULL,
                search_vector TSVECTOR GENERATED ALWAYS AS (
                    to_tsvector('english', content)
                ) STORED,
                UNIQUE (file_id, chunk_index)
            )
            """);

        jdbcTemplate.execute("""
            CREATE INDEX IF NOT EXISTS idx_cloudvault_chunks_search
            ON cloudvault_text_chunks USING GIN (search_vector)
            """);

        jdbcTemplate.execute("""
            CREATE INDEX IF NOT EXISTS idx_cloudvault_chunks_file
            ON cloudvault_text_chunks (file_id)
            """);
    }

    public void addText(String text, String fileId, String filename) {
        jdbcTemplate.update(
                "DELETE FROM cloudvault_text_chunks WHERE file_id = ?",
                fileId
        );

        jdbcTemplate.update("""
            INSERT INTO cloudvault_text_chunks
                (file_id, filename, chunk_index, content)
            VALUES (?, ?, ?, ?)
            """,
                fileId, filename, 0, text
        );
    }

    public synchronized void ensureIndexed(
            Long fileId, String username) throws Exception {

        fileService.verifyOwnership(fileId, username);
        FileMetadata metadata = fileService.getFileMetadata(fileId);

        if (metadata.getAiIndexStatus() == AiIndexStatus.READY) {
            System.out.println("AI index already exists for file: " + fileId);
            return;
        }

        fileService.updateAiIndexStatus(fileId, AiIndexStatus.INDEXING);

        try {
            ingestFile(fileId, username);

            fileService.updateAiIndexStatus(fileId, AiIndexStatus.READY);
            System.out.println("AI indexing completed for file: " + fileId);

        } catch (Exception e) {
            fileService.updateAiIndexStatus(fileId, AiIndexStatus.FAILED);
            System.err.println("AI indexing failed for file: " + fileId);
            throw e;
        }
    }

    public void ingestFile(Long fileId, String username) throws Exception {

        FileMetadata metadata = fileService.getFileMetadata(fileId);

        byte[] fileBytes = fileService.downloadFile(fileId, username);

        String text = documentExtractionService.extractText(
                fileBytes,
                metadata.getContentType()
        );

        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException(
                    "No readable text found in the document"
            );
        }

        List<String> chunks = createChunks(text, 1500, 200);

        if (chunks.isEmpty()) {
            throw new IllegalArgumentException(
                    "No chunks were created from the document"
            );
        }

        // Remove old chunks so retries do not duplicate indexed content.
        jdbcTemplate.update(
                "DELETE FROM cloudvault_text_chunks WHERE file_id = ?",
                fileId.toString()
        );

        for (int i = 0; i < chunks.size(); i++) {
            jdbcTemplate.update("""
                INSERT INTO cloudvault_text_chunks
                    (file_id, filename, chunk_index, content)
                VALUES (?, ?, ?, ?)
                """,
                    fileId.toString(),
                    metadata.getFileName(),
                    i,
                    chunks.get(i)
            );
        }

        System.out.printf(
                "Stored %d searchable chunks for file %d%n",
                chunks.size(), fileId
        );
    }

    private List<String> createChunks(
            String text, int chunkSize, int overlap) {

        java.util.ArrayList<String> chunks = new java.util.ArrayList<>();

        int start = 0;

        while (start < text.length()) {
            int end = Math.min(start + chunkSize, text.length());

            chunks.add(text.substring(start, end));

            if (end == text.length()) {
                break;
            }

            start = end - overlap;
        }

        return chunks;
    }
}
