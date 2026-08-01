package com.jyong.ai.service.impl;

import com.jyong.ai.config.AiProperties;
import com.jyong.ai.exception.AiServiceException;
import com.jyong.ai.model.ChatResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class OpenAiCompatibleChatServiceTests {

    private MockRestServiceServer server;
    private OpenAiCompatibleChatService service;

    @BeforeEach
    void setUp() {
        RestTemplate restTemplate = new RestTemplate();
        server = MockRestServiceServer.bindTo(restTemplate).build();
        AiProperties properties = new AiProperties();
        properties.getOpenaiCompatible().setBaseUrl("https://example.test/");
        properties.getOpenaiCompatible().setApiKey("secret");
        properties.getOpenaiCompatible().setModel("demo-model");
        service = new OpenAiCompatibleChatService(restTemplate, properties);
    }

    @Test
    void mapsChatRequestAndResponse() {
        server.expect(once(), requestTo("https://example.test/v1/chat/completions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer secret"))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json("{\"model\":\"demo-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hello\"}]}"))
                .andRespond(withSuccess("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"world\"},\"finish_reason\":\"stop\",\"index\":0}]}", MediaType.APPLICATION_JSON));

        ChatResponse response = service.chat("hello");

        assertThat(response.getContent()).isEqualTo("world");
        assertThat(response.getProvider()).isEqualTo("openai-compatible");
        assertThat(response.getModel()).isEqualTo("demo-model");
        server.verify();
    }

    @Test
    void rejectsEmptyChoices() {
        server.expect(requestTo("https://example.test/v1/chat/completions"))
                .andRespond(withSuccess("{\"choices\":[]}", MediaType.APPLICATION_JSON));

        assertCode("UPSTREAM_INVALID_RESPONSE");
    }

    @Test
    void mapsAuthenticationFailure() {
        server.expect(requestTo("https://example.test/v1/chat/completions"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertCode("UPSTREAM_AUTH_ERROR");
    }

    @Test
    void mapsServerFailure() {
        server.expect(requestTo("https://example.test/v1/chat/completions"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertCode("UPSTREAM_ERROR");
    }

    private void assertCode(String code) {
        assertThatThrownBy(() -> service.chat("hello"))
                .isInstanceOf(AiServiceException.class)
                .extracting("code")
                .isEqualTo(code);
        server.verify();
    }
}
