package com.jyong.ai.controller;

import com.jyong.ai.model.ChatResponse;
import com.jyong.ai.exception.AiServiceException;
import com.jyong.ai.service.AiChatService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AiChatController.class)
class AiChatControllerTests {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private AiChatService aiChatService;

    @Test
    void returnsProviderNeutralChatResponse() throws Exception {
        given(aiChatService.chat("问题")).willReturn(new ChatResponse("回答", "mock", "mock-model"));

        mockMvc.perform(post("/api/ai/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\" 问题 \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("回答"))
                .andExpect(jsonPath("$.provider").value("mock"))
                .andExpect(jsonPath("$.model").value("mock-model"));
    }

    @Test
    void rejectsMissingMessage() throws Exception {
        assertInvalid("{}", "message 不能为空");
    }

    @Test
    void rejectsBlankMessage() throws Exception {
        assertInvalid("{\"message\":\"   \"}", "message 不能为空");
    }

    @Test
    void rejectsMessageLongerThanLimit() throws Exception {
        String longMessage = new String(new char[4001]).replace('\0', 'a');
        assertInvalid("{\"message\":\"" + longMessage + "\"}", "message 长度不能超过 4000 个字符");
    }

    @Test
    void rejectsMalformedJson() throws Exception {
        assertInvalid("{", "请求体格式错误");
    }

    @Test
    void mapsUpstreamTimeoutWithoutLeakingCause() throws Exception {
        given(aiChatService.chat(anyString())).willThrow(new AiServiceException(
                "UPSTREAM_TIMEOUT", "AI 服务响应超时", HttpStatus.GATEWAY_TIMEOUT,
                new RuntimeException("secret upstream detail")));

        mockMvc.perform(post("/api/ai/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"问题\"}"))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.code").value("UPSTREAM_TIMEOUT"))
                .andExpect(jsonPath("$.message").value("AI 服务响应超时"))
                .andExpect(jsonPath("$.cause").doesNotExist())
                .andExpect(jsonPath("$.detail").doesNotExist());
    }

    private void assertInvalid(String body, String message) throws Exception {
        mockMvc.perform(post("/api/ai/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").value(message))
                .andExpect(jsonPath("$.timestamp").exists());
    }
}
