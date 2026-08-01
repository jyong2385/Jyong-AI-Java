package com.jyong.ai.service.impl;

import com.jyong.ai.model.ChatResponse;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MockAiChatServiceTests {

    @Test
    void returnsDeterministicLocalResponse() {
        MockAiChatService service = new MockAiChatService();

        ChatResponse response = service.chat("什么是大语言模型？");

        assertThat(response.getContent()).isEqualTo("Mock AI 收到消息：什么是大语言模型？");
        assertThat(response.getProvider()).isEqualTo("mock");
        assertThat(response.getModel()).isEqualTo("mock-model");
    }
}
