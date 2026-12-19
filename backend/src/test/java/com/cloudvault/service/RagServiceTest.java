package com.cloudvault.service;

import com.cloudvault.service.DocumentExtractionService.ExtractedPage;
import com.cloudvault.service.RagIngestionService.StructuredChunk;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import reactor.core.publisher.Flux;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RagServiceTest {

    private static ChatResponse chunk(String text, String finishReason) {
        ChatGenerationMetadata meta = ChatGenerationMetadata.builder()
                .finishReason(finishReason)
                .build();
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text), meta)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void askStreamStripsThinkTagsAndUsesMockedChatModel() throws Exception {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        ChatModel chatModel = mock(ChatModel.class);
        RagIngestionService ingestionService = mock(RagIngestionService.class);
        FileService fileService = mock(FileService.class);

        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of(new RagService.ChunkRow(0, 2, "Security", "CloudVault uses AES-256-GCM encryption.")));
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(), any(), any(), any()))
                .thenReturn(List.of(new RagService.ChunkRow(0, 2, "Security", "CloudVault uses AES-256-GCM encryption.")));
        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(
                chunk("<thi", null),
                chunk("nk>internal reasoning</think>AES-256-GCM", null),
                chunk(" is used (Page 2).", "STOP")
        ));

        RagService ragService = new RagService(jdbcTemplate, chatModel, ingestionService, fileService, true, "test-key");
        List<String> tokens = ragService.askStream("1", "What encryption?", "alice").collectList().block();

        assertEquals(List.of("AES-256-GCM", " is used (Page 2)."), tokens);
        verify(fileService).verifyOwnership(1L, "alice");
        verify(ingestionService).ensureIndexed(1L, "alice");
        verify(chatModel).stream(any(Prompt.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void summarizeStreamAppendsTruncationNoticeAndHandlesRateLimits() throws Exception {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        ChatModel chatModel = mock(ChatModel.class);
        RagIngestionService ingestionService = mock(RagIngestionService.class);
        FileService fileService = mock(FileService.class);

        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq("1"), eq(120)))
                .thenReturn(List.of(
                        new RagService.ChunkRow(0, 1, "Overview", "Chunk 0 intro."),
                        new RagService.ChunkRow(1, 2, "Details", "Chunk 1 details.")
                ));
        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(
                chunk("Partial summary", "LENGTH")
        ));

        RagService enabled = new RagService(jdbcTemplate, chatModel, ingestionService, fileService, true, "test-key");
        String joined = String.join("", enabled.summarizeStream("1", "alice").collectList().block());
        assertTrue(joined.startsWith("Partial summary"));
        assertTrue(joined.contains("Output reached the model's token limit"));

        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.error(new RuntimeException("429 quota exceeded")));
        assertEquals(List.of(RagService.AI_RATE_LIMIT_MESSAGE),
                enabled.summarizeStream("1", "alice").collectList().block());

        RagService disabled = new RagService(jdbcTemplate, null, ingestionService, fileService, false, "disabled");
        assertEquals(List.of("AI features are currently disabled or unconfigured."),
                disabled.summarizeStream("1", "alice").collectList().block());
    }

    @Test
    void structuredChunkingPreservesPageAndSectionMetadata() {
        RagIngestionService ingestionService = new RagIngestionService(null, null, null);
        List<ExtractedPage> pages = List.of(
                new ExtractedPage(1, "1. Introduction\n\nCloudVault encrypts all user payloads.\n\nEach chunk is deduplicated."),
                new ExtractedPage(2, "2. Retention Policy\n\nAudit logs are retained for 90 days.")
        );

        List<StructuredChunk> chunks = ingestionService.createStructuredChunks(pages, 1200, 150);
        assertFalse(chunks.isEmpty());
        assertEquals(1, chunks.get(0).pageNumber());
        assertEquals("1. Introduction", chunks.get(0).sectionTitle());
    }
}
