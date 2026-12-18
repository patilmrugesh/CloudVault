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

        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(), any(), any()))
                .thenReturn(List.of("CloudVault uses AES-256-GCM encryption."));
        when(chatModel.stream(anyString())).thenReturn(Flux.just("AES-256-GCM", " is used."));

        RagService ragService = new RagService(jdbcTemplate, chatModel, ingestionService);
        List<String> tokens = ragService.askStream("1", "What encryption?", "alice").collectList().block();

        assertEquals(List.of("AES-256-GCM", " is used."), tokens);
        verify(ingestionService).ensureIndexed(1L, "alice");
        verify(chatModel).stream(anyString());
    }
}
