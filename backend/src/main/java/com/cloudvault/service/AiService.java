package com.cloudvault.service;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class AiService {

    private final ChatModel chatModel;
    private final boolean aiEnabled;
    private final String apiKey;
    private final String modelName;

    public AiService(
            @Autowired(required = false) ChatModel chatModel,
            @Value("${app.ai.enabled:false}") boolean aiEnabled,
            @Value("${spring.ai.openai.api-key:disabled}") String apiKey,
            @Value("${app.ai.model:${spring.ai.openai.chat.options.model:openai/gpt-oss-20b}}") String modelName) {
        this.chatModel = chatModel;
        this.aiEnabled = aiEnabled;
        this.apiKey = apiKey;
        this.modelName = (modelName == null || modelName.isBlank()) ? "openai/gpt-oss-20b" : modelName.trim();
    }

    public String ask(String message) {
        if (!aiEnabled || chatModel == null || apiKey == null || apiKey.isBlank() || "disabled".equals(apiKey)) {
            return "AI features are currently disabled or unconfigured.";
        }
        try {
            OpenAiChatOptions options = OpenAiChatOptions.builder()
                    .model(modelName)
                    .build();
            var response = chatModel.call(new Prompt(message, options));
            return response != null && response.getResult() != null && response.getResult().getOutput() != null
                    ? response.getResult().getOutput().getText()
                    : "";
        } catch (Exception e) {
            return "AI service is temporarily unavailable. Core file storage remains operational.";
        }
    }
}
