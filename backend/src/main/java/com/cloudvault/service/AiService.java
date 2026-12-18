package com.cloudvault.service;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class AiService {

    private final ChatModel chatModel;
    private final boolean aiEnabled;
    private final String apiKey;

    public AiService(
            @Autowired(required = false) ChatModel chatModel,
            @Value("${app.ai.enabled:false}") boolean aiEnabled,
            @Value("${spring.ai.openai.api-key:disabled}") String apiKey) {
        this.chatModel = chatModel;
        this.aiEnabled = aiEnabled;
        this.apiKey = apiKey;
    }

    public String ask(String message) {
        if (!aiEnabled || chatModel == null || apiKey == null || apiKey.isBlank() || "disabled".equals(apiKey)) {
            return "AI features are currently disabled or unconfigured.";
        }
        try {
            return chatModel.call(message);
        } catch (Exception e) {
            return "AI service is temporarily unavailable. Core file storage remains operational.";
        }
    }
}
