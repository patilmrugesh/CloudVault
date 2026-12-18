package com.cloudvault.service;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class AiService {

    private final ChatModel chatModel;
    private final boolean aiEnabled;

    public AiService(
            @Autowired(required = false) @Qualifier("deepSeekChatModel") ChatModel chatModel,
            @Value("${app.ai.enabled:false}") boolean aiEnabled) {
        this.chatModel = chatModel;
        this.aiEnabled = aiEnabled;
    }

    public String ask(String message) {
        if (!aiEnabled || chatModel == null) {
            return "AI features are disabled on this server.";
        }
        return chatModel.call(message);
    }
}
