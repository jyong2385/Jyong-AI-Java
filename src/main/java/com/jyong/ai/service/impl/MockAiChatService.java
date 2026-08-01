package com.jyong.ai.service.impl;

import com.jyong.ai.model.ChatResponse;
import com.jyong.ai.service.AiChatService;
import com.jyong.ai.structured.exception.InvalidStructuredOutputRequestException;
import com.jyong.ai.structured.model.StructuredChatResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = "ai.provider", havingValue = "mock", matchIfMissing = true)
public class MockAiChatService implements AiChatService {

    @Override
    public ChatResponse chat(String message) {
        return new ChatResponse("Mock AI 收到消息：" + message, "mock", "mock-model");
    }

    @Override
    public <T> StructuredChatResponse<T> chat(String message, Class<T> responseType) {
        try {
            // Mock 模式只用于本地演示：创建空 JavaBean，真实结构约束由 OpenAI-compatible 实现展示。
            return new StructuredChatResponse<>(
                    responseType.getDeclaredConstructor().newInstance(), "mock", "mock-model", 1);
        } catch (ReflectiveOperationException exception) {
            throw new InvalidStructuredOutputRequestException("Mock 模式无法创建目标返回类型", exception);
        }
    }
}
