package com.cloudvault.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;

@Slf4j
@Service
public class RagService {
    private static final int MAX_CONTEXT_CHARS = 8000;
    private static final Duration STREAM_TIMEOUT = Duration.ofSeconds(45);

    private final JdbcTemplate jdbcTemplate;
    private final ChatModel chatModel;
    private final RagIngestionService ragIngestionService;
    private final FileService fileService;
    private final boolean aiEnabled;
    private final String apiKey;

    public RagService(
            JdbcTemplate jdbcTemplate,
            @Autowired(required = false) ChatModel chatModel,
            RagIngestionService ragIngestionService,
            FileService fileService,
            @Value("${app.ai.enabled:false}") boolean aiEnabled,
            @Value("${spring.ai.openai.api-key:disabled}") String apiKey) {

        this.jdbcTemplate = jdbcTemplate;
        this.chatModel = chatModel;
        this.ragIngestionService = ragIngestionService;
        this.fileService = fileService;
        this.aiEnabled = aiEnabled;
        this.apiKey = apiKey;
    }

    private boolean isAiReady() {
        return aiEnabled && chatModel != null && apiKey != null && !apiKey.isBlank() && !"disabled".equals(apiKey);
    }

    private String boundContext(String context) {
        if (context == null) return "";
        return context.length() <= MAX_CONTEXT_CHARS ? context : context.substring(0, MAX_CONTEXT_CHARS);
    }

    public static final String AI_FALLBACK_MESSAGE =
            "AI service is temporarily unavailable or rate-limited. Core file storage remains operational.";

    private Flux<String> streamWithGuards(String prompt) {
        return chatModel.stream(prompt)
                .filter(text -> text != null && !text.isEmpty())
                .timeout(STREAM_TIMEOUT)
                .onErrorResume(err -> {
                    log.error("AI stream failed: {}: {}", err.getClass().getSimpleName(), err.getMessage());
                    return Flux.just(AI_FALLBACK_MESSAGE);
                });
    }

    private List<String> retrieveOrderedChunks(String fileId, int limit) {
        String sql = """
                SELECT content
                FROM cloudvault_text_chunks
                WHERE file_id = ?
                ORDER BY chunk_index ASC
                LIMIT ?
                """;
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> rs.getString("content"),
                fileId,
                limit
        );
    }

    private String retrieveContext(String fileId, String question) {

        String sql = """
        SELECT content
        FROM cloudvault_text_chunks
        WHERE file_id = ?
          AND search_vector @@ plainto_tsquery('english', ?)
        ORDER BY ts_rank(
            search_vector,
            plainto_tsquery('english', ?)
        ) DESC
        LIMIT 4
        """;

        List<String> chunks = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> rs.getString("content"),
                fileId,
                question,
                question
        );

        System.out.println("========== RAG RETRIEVAL ==========");
        System.out.println("File ID: " + fileId);
        System.out.println("Retrieved chunks: " + chunks.size());
        System.out.println("===================================");

        return String.join("\n\n", chunks);
    }

    // =========================================================
    // STREAMING QUESTION
    // =========================================================

    public Flux<String> askStream(
            String fileId,
            String question,
            String username) {

        try {
            if (!isAiReady()) {
                return Flux.just("AI features are currently disabled or unconfigured.");
            }
            Long parsedId = Long.valueOf(fileId);
            fileService.verifyOwnership(parsedId, username);

            // Index document only if necessary
            ragIngestionService.ensureIndexed(
                    parsedId,
                    username
            );

            String context = boundContext(
                    retrieveContext(
                            fileId,
                            question
                    )
            );

            if (context.isBlank()) {

                return Flux.just(
                        "I don't have enough information in the document."
                );
            }

            String prompt = """
                    You are CloudVault AI, a document analysis assistant.

                    Answer the user's question using ONLY the provided document context.

                    Rules:
                    - Do not invent information.
                    - Do not use outside knowledge.
                    - If the answer cannot be found in the context, say:
                      "I don't have enough information in the document."

                    DOCUMENT CONTEXT:
                    %s

                    USER QUESTION:
                    %s
                    """.formatted(
                    context,
                    question
            );

            System.out.println(
                    "========== AI STREAM REQUEST =========="
            );

            System.out.println(
                    "Prompt characters: "
                            + prompt.length()
            );

            System.out.println(
                    "======================================="
            );

            /*
             * chatModel.stream(prompt) already returns Flux<String>
             */
            return streamWithGuards(prompt);

        } catch (Exception e) {

            return Flux.error(e);
        }
    }


    // =========================================================
    // STREAMING SUMMARY
    // =========================================================

    public Flux<String> summarizeStream(
            String fileId,
            String username) {

        try {
            if (!isAiReady()) {
                return Flux.just("AI features are currently disabled or unconfigured.");
            }
            Long parsedId = Long.valueOf(fileId);
            fileService.verifyOwnership(parsedId, username);

            // Index document only if necessary
            ragIngestionService.ensureIndexed(
                    parsedId,
                    username
            );

            String context = boundContext(String.join("\n\n", retrieveOrderedChunks(fileId, 6)));

            if (context.isBlank()) {

                return Flux.just(
                        "I don't have enough information in the document."
                );
            }

            String prompt = """
                    You are CloudVault AI, a document summarization assistant.

                    Summarize the provided document context.

                    Include:
                    - Main topic
                    - Key points
                    - Important facts
                    - Important dates or events
                    - Important people or organizations
                    - Conclusions, if present

                    Rules:
                    - Use ONLY the provided document context.
                    - Do not invent information.
                    - Keep the summary clear and well organized.

                    DOCUMENT CONTEXT:
                    %s
                    """.formatted(context);

            System.out.println(
                    "========== AI SUMMARY STREAM =========="
            );

            System.out.println(
                    "Prompt characters: "
                            + prompt.length()
            );

            System.out.println(
                    "======================================="
            );

            return streamWithGuards(prompt);

        } catch (Exception e) {

            return Flux.error(e);
        }
    }


    // =========================================================
    // STREAMING DETAILED NOTES
    // =========================================================

    public Flux<String> generateDetailedNotesStream(
            String fileId,
            String username) {

        try {
            if (!isAiReady()) {
                return Flux.just("AI features are currently disabled or unconfigured.");
            }
            Long parsedId = Long.valueOf(fileId);
            fileService.verifyOwnership(parsedId, username);

            // Index document only if necessary
            ragIngestionService.ensureIndexed(
                    parsedId,
                    username
            );

            String context = boundContext(String.join("\n\n", retrieveOrderedChunks(fileId, 6)));

            if (context.isBlank()) {

                return Flux.just(
                        "I don't have enough information in the document."
                );
            }

            String prompt = """
                    You are CloudVault AI, a detailed document-notes assistant.

                    Create detailed notes from the provided document context.

                    Organize the notes using:
                    - Main topics
                    - Subtopics
                    - Important facts
                    - Key concepts
                    - Important people
                    - Important dates
                    - Important events
                    - Numbers or statistics
                    - Conclusions

                    Use headings and bullet points where appropriate.

                    Rules:
                    - Use ONLY the provided document context.
                    - Do not invent or assume information.
                    - Preserve important details.

                    DOCUMENT CONTEXT:
                    %s
                    """.formatted(context);

            System.out.println(
                    "========== AI NOTES STREAM =========="
            );

            System.out.println(
                    "Prompt characters: "
                            + prompt.length()
            );

            System.out.println(
                    "====================================="
            );

            return streamWithGuards(prompt);

        } catch (Exception e) {

            return Flux.error(e);
        }
    }
}