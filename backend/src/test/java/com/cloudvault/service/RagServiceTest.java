package com.cloudvault.service;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import reactor.core.publisher.Flux;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RagServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void askStreamUsesMockedChatModelWithoutExternalLlm() throws Exception {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        ChatModel chatModel = mock(ChatModel.class);
        RagIngestionService ingestionService = mock(RagIngestionService.class);
        FileService fileService = mock(FileService.class);

        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(), any(), any()))
                .thenReturn(List.of("CloudVault uses AES-256-GCM encryption."));
        when(chatModel.stream(anyString())).thenReturn(Flux.just("AES-256-GCM", " is used."));

        RagService ragService = new RagService(jdbcTemplate, chatModel, ingestionService, fileService, true, "test-key");
        List<String> tokens = ragService.askStream("1", "What encryption?", "alice").collectList().block();

        assertEquals(List.of("AES-256-GCM", " is used."), tokens);
        verify(fileService).verifyOwnership(1L, "alice");
        verify(ingestionService).ensureIndexed(1L, "alice");
        verify(chatModel).stream(anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void summarizeStreamUsesOrderedChunksAndGracefullyHandlesErrors() throws Exception {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        ChatModel chatModel = mock(ChatModel.class);
        RagIngestionService ingestionService = mock(RagIngestionService.class);
        FileService fileService = mock(FileService.class);

        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq("1"), eq(6)))
                .thenReturn(List.of("Chunk 0 intro.", "Chunk 1 details."));
        when(chatModel.stream(anyString())).thenReturn(Flux.just("Summary."));

        RagService enabled = new RagService(jdbcTemplate, chatModel, ingestionService, fileService, true, "test-key");
        assertEquals(List.of("Summary."), enabled.summarizeStream("1", "alice").collectList().block());

        when(chatModel.stream(anyString())).thenReturn(Flux.error(new RuntimeException("429 quota exceeded")));
        assertEquals(List.of("AI service is temporarily unavailable or rate-limited. Core file storage remains operational."),
                enabled.summarizeStream("1", "alice").collectList().block());

        RagService disabled = new RagService(jdbcTemplate, null, ingestionService, fileService, false, "disabled");
        assertEquals(List.of("AI features are currently disabled or unconfigured."),
                disabled.summarizeStream("1", "alice").collectList().block());
    }
}
