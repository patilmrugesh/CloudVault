package com.cloudvault.service;

import com.cloudvault.model.AiIndexStatus;
import com.cloudvault.model.FileMetadata;
import com.cloudvault.service.DocumentExtractionService.ExtractedPage;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

@Slf4j
@Service
public class RagIngestionService {

    private static final int TARGET_CHUNK_CHARS = 1200;
    private static final int CHUNK_OVERLAP_CHARS = 180;
    private static final Pattern NUMBERED_HEADING = Pattern.compile("^(\\d+(\\.\\d+)*[.)]?\\s+\\S.{2,80})$");
    private static final Pattern MARKDOWN_HEADING = Pattern.compile("^#{1,4}\\s+\\S.{1,85}$");

    public record StructuredChunk(int pageNumber, String sectionTitle, String content) {}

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
                page_number INTEGER,
                section_title TEXT,
                char_count INTEGER,
                content TEXT NOT NULL,
                search_vector TSVECTOR GENERATED ALWAYS AS (
                    to_tsvector('english', content)
                ) STORED,
                UNIQUE (file_id, chunk_index)
            )
            """);

        jdbcTemplate.execute("ALTER TABLE cloudvault_text_chunks ADD COLUMN IF NOT EXISTS page_number INTEGER");
        jdbcTemplate.execute("ALTER TABLE cloudvault_text_chunks ADD COLUMN IF NOT EXISTS section_title TEXT");
        jdbcTemplate.execute("ALTER TABLE cloudvault_text_chunks ADD COLUMN IF NOT EXISTS char_count INTEGER");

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
                (file_id, filename, chunk_index, page_number, section_title, char_count, content)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """,
                fileId, filename, 0, 1, null, text != null ? text.length() : 0, text
        );
    }

    public synchronized void ensureIndexed(
            Long fileId, String username) throws Exception {

        fileService.verifyOwnership(fileId, username);
        FileMetadata metadata = fileService.getFileMetadata(fileId);

        if (metadata.getAiIndexStatus() == AiIndexStatus.READY) {
            return;
        }

        fileService.updateAiIndexStatus(fileId, AiIndexStatus.INDEXING);

        try {
            ingestFile(fileId, username);
            fileService.updateAiIndexStatus(fileId, AiIndexStatus.READY);
            log.info("AI indexing completed for file {}", fileId);
        } catch (Exception e) {
            fileService.updateAiIndexStatus(fileId, AiIndexStatus.FAILED);
            log.warn("AI indexing failed for file {}: {}", fileId, e.getMessage());
            throw e;
        }
    }

    public void ingestFile(Long fileId, String username) throws Exception {
        FileMetadata metadata = fileService.getFileMetadata(fileId);
        byte[] fileBytes = fileService.downloadFile(fileId, username);

        List<ExtractedPage> pages = documentExtractionService.extractDocumentPages(
                fileBytes,
                metadata.getContentType(),
                metadata.getFileName()
        );

        List<StructuredChunk> chunks = createStructuredChunks(pages, TARGET_CHUNK_CHARS, CHUNK_OVERLAP_CHARS);
        if (chunks.isEmpty()) {
            throw new NoReadableTextException("No readable text found in the document");
        }

        jdbcTemplate.update(
                "DELETE FROM cloudvault_text_chunks WHERE file_id = ?",
                fileId.toString()
        );

        for (int i = 0; i < chunks.size(); i++) {
            StructuredChunk chunk = chunks.get(i);
            jdbcTemplate.update("""
                INSERT INTO cloudvault_text_chunks
                    (file_id, filename, chunk_index, page_number, section_title, char_count, content)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                    fileId.toString(),
                    metadata.getFileName(),
                    i,
                    chunk.pageNumber(),
                    chunk.sectionTitle(),
                    chunk.content().length(),
                    chunk.content()
            );
        }

        log.info("Stored {} structured chunks for file {}", chunks.size(), fileId);
    }

    List<StructuredChunk> createStructuredChunks(
            List<ExtractedPage> pages, int targetSize, int overlap) {
        List<StructuredChunk> result = new ArrayList<>();
        if (pages == null || pages.isEmpty()) {
            return result;
        }

        String currentSection = null;
        StringBuilder buffer = new StringBuilder();
        int bufferPage = pages.get(0).pageNumber();
        String bufferSection = null;

        for (ExtractedPage page : pages) {
            String pageText = normalizeWhitespace(page.text());
            if (pageText.isBlank()) {
                continue;
            }

            String[] paragraphs = pageText.split("\\n\\s*\\n");
            for (String rawPara : paragraphs) {
                String para = rawPara.trim();
                if (para.isEmpty()) {
                    continue;
                }

                if (isLikelyHeading(para)) {
                    currentSection = para.replaceFirst("^#{1,4}\\s+", "").trim();
                }

                if (buffer.isEmpty()) {
                    bufferPage = page.pageNumber();
                    bufferSection = currentSection;
                }

                if (para.length() > targetSize) {
                    if (!buffer.isEmpty()) {
                        result.add(new StructuredChunk(bufferPage, bufferSection, buffer.toString().trim()));
                        buffer.setLength(0);
                    }
                    List<String> splitParts = splitLongParagraph(para, targetSize, overlap);
                    for (String part : splitParts) {
                        result.add(new StructuredChunk(page.pageNumber(), currentSection, part));
                    }
                    continue;
                }

                if (!buffer.isEmpty() && buffer.length() + 2 + para.length() > targetSize) {
                    String completed = buffer.toString().trim();
                    result.add(new StructuredChunk(bufferPage, bufferSection, completed));

                    String tail = extractWordSafeTail(completed, overlap);
                    buffer.setLength(0);
                    if (!tail.isEmpty()) {
                        buffer.append(tail).append("\n\n");
                    }
                    bufferPage = page.pageNumber();
                    bufferSection = currentSection;
                }

                if (!buffer.isEmpty() && !buffer.toString().endsWith("\n\n")) {
                    buffer.append("\n\n");
                }
                buffer.append(para);
            }
        }

        if (!buffer.isEmpty()) {
            String remaining = buffer.toString().trim();
            if (!remaining.isEmpty()) {
                result.add(new StructuredChunk(bufferPage, bufferSection, remaining));
            }
        }

        return result;
    }

    private String normalizeWhitespace(String text) {
        if (text == null) return "";
        return text.replace("\r\n", "\n")
                .replace("\r", "\n")
                .replaceAll("[ \\t]+\\n", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }

    private boolean isLikelyHeading(String para) {
        if (para.contains("\n") || para.length() > 90 || para.length() < 3) {
            return false;
        }
        if (para.endsWith(".") || para.endsWith(",") || para.endsWith(";")) {
            return false;
        }
        if (MARKDOWN_HEADING.matcher(para).matches() || NUMBERED_HEADING.matcher(para).matches()) {
            return true;
        }
        String lettersOnly = para.replaceAll("[^A-Za-z]", "");
        return !lettersOnly.isEmpty() && lettersOnly.equals(lettersOnly.toUpperCase()) && para.split("\\s+").length <= 10;
    }

    private List<String> splitLongParagraph(String para, int targetSize, int overlap) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        while (start < para.length()) {
            int end = Math.min(start + targetSize, para.length());
            if (end < para.length()) {
                int sentenceBreak = para.lastIndexOf(". ", end);
                if (sentenceBreak > start + targetSize / 2) {
                    end = sentenceBreak + 1;
                } else {
                    int spaceBreak = para.lastIndexOf(' ', end);
                    if (spaceBreak > start + targetSize / 2) {
                        end = spaceBreak;
                    }
                }
            }
            String slice = para.substring(start, end).trim();
            if (!slice.isEmpty()) {
                parts.add(slice);
            }
            if (end >= para.length()) {
                break;
            }
            int nextStart = Math.max(start + 1, end - overlap);
            int nextSpace = para.indexOf(' ', nextStart);
            if (nextSpace > nextStart && nextSpace < end) {
                nextStart = nextSpace + 1;
            }
            start = nextStart;
        }
        return parts;
    }

    private String extractWordSafeTail(String text, int overlap) {
        if (overlap <= 0 || text.length() <= overlap) {
            return "";
        }
        int start = text.length() - overlap;
        int space = text.indexOf(' ', start);
        if (space > start && space < text.length() - 1) {
            return text.substring(space + 1).trim();
        }
        return text.substring(start).trim();
    }
}
