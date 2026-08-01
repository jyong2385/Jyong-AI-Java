package com.jyong.ai.service.impl;

import com.jyong.ai.config.AiProperties;
import com.jyong.ai.exception.AiServiceException;
import com.jyong.ai.model.ChatResponse;
import com.jyong.ai.service.AiChatService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.Collections;
import java.util.List;
import java.net.SocketTimeoutException;

@Service
@ConditionalOnProperty(name = "ai.provider", havingValue = "openai-compatible")
public class OpenAiCompatibleChatService implements AiChatService {

    private final RestTemplate restTemplate;
    private final AiProperties.OpenAiCompatible config;

    public OpenAiCompatibleChatService(RestTemplate restTemplate, AiProperties properties) {
        this.restTemplate = restTemplate;
        this.config = properties.getOpenaiCompatible();
        if (!StringUtils.hasText(config.getApiKey())) {
            throw new IllegalStateException("AI_API_KEY must be configured when ai.provider=openai-compatible");
        }
    }

    @Override
    public ChatResponse chat(String message) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(config.getApiKey());
        ChatCompletionRequest request = new ChatCompletionRequest(
                config.getModel(), Collections.singletonList(new Message("user", message)));
        try {
            ResponseEntity<ChatCompletionResponse> response = restTemplate.postForEntity(
                    endpoint(), new HttpEntity<>(request, headers), ChatCompletionResponse.class);
            String content = firstContent(response.getBody());
            return new ChatResponse(content, "openai-compatible", config.getModel());
        } catch (AiServiceException exception) {
            throw exception;
        } catch (HttpStatusCodeException exception) {
            if (exception.getStatusCode() == HttpStatus.UNAUTHORIZED
                    || exception.getStatusCode() == HttpStatus.FORBIDDEN) {
                throw failure("UPSTREAM_AUTH_ERROR", "AI 服务鉴权失败", HttpStatus.BAD_GATEWAY, exception);
            }
            throw failure("UPSTREAM_ERROR", "AI 服务调用失败", HttpStatus.BAD_GATEWAY, exception);
        } catch (ResourceAccessException exception) {
            if (isTimeout(exception)) {
                throw failure("UPSTREAM_TIMEOUT", "AI 服务响应超时", HttpStatus.GATEWAY_TIMEOUT, exception);
            }
            throw failure("UPSTREAM_ERROR", "AI 服务调用失败", HttpStatus.BAD_GATEWAY, exception);
        } catch (RestClientException exception) {
            throw failure("UPSTREAM_ERROR", "AI 服务调用失败", HttpStatus.BAD_GATEWAY, exception);
        }
    }

    private String endpoint() {
        return config.getBaseUrl().replaceAll("/+$", "") + "/v1/chat/completions";
    }

    private String firstContent(ChatCompletionResponse response) {
        Choice firstChoice = response == null || response.getChoices() == null
                || response.getChoices().isEmpty() ? null : response.getChoices().get(0);
        if (firstChoice == null || firstChoice.getMessage() == null
                || !StringUtils.hasText(firstChoice.getMessage().getContent())) {
            throw failure("UPSTREAM_INVALID_RESPONSE", "AI 服务返回了无效响应",
                    HttpStatus.BAD_GATEWAY, null);
        }
        return firstChoice.getMessage().getContent();
    }

    private boolean isTimeout(Throwable exception) {
        Throwable current = exception;
        while (current != null) {
            if (current instanceof SocketTimeoutException
                    || "ConnectTimeoutException".equals(current.getClass().getSimpleName())) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private AiServiceException failure(String code, String message, HttpStatus status, Throwable cause) {
        return new AiServiceException(code, message, status, cause);
    }

    public static class ChatCompletionRequest {
        private final String model;
        private final List<Message> messages;
        public ChatCompletionRequest(String model, List<Message> messages) {
            this.model = model;
            this.messages = messages;
        }
        public String getModel() { return model; }
        public List<Message> getMessages() { return messages; }
    }

    public static class Message {
        private String role;
        private String content;
        public Message() { }
        public Message(String role, String content) { this.role = role; this.content = content; }
        public String getRole() { return role; }
        public void setRole(String role) { this.role = role; }
        public String getContent() { return content; }
        public void setContent(String content) { this.content = content; }
    }

    public static class ChatCompletionResponse {
        private List<Choice> choices;
        public List<Choice> getChoices() { return choices; }
        public void setChoices(List<Choice> choices) { this.choices = choices; }
    }

    public static class Choice {
        private Message message;
        public Message getMessage() { return message; }
        public void setMessage(Message message) { this.message = message; }
    }
}
