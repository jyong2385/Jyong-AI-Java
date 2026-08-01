package com.jyong.ai.service.impl;

import com.jyong.ai.model.ChatResponse;
import com.jyong.ai.service.AiChatService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = "ai.provider", havingValue = "mock", matchIfMissing = true)
public class MockAiChatService implements AiChatService {

    @Override
    public ChatResponse chat(String message) {
        return new ChatResponse("Mock AI 收到消息：" + message, "mock", "mock-model");
    }
}
