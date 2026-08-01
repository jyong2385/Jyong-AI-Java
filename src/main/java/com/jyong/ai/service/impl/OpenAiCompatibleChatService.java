package com.jyong.ai.service.impl;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jyong.ai.config.AiProperties;
import com.jyong.ai.exception.AiServiceException;
import com.jyong.ai.model.ChatResponse;
import com.jyong.ai.service.AiChatService;
import com.jyong.ai.structured.exception.InvalidStructuredOutputRequestException;
import com.jyong.ai.structured.exception.StructuredOutputException;
import com.jyong.ai.structured.model.StructuredChatResponse;
import com.jyong.ai.structured.model.StructuredResponseFormat;
import com.jyong.ai.structured.prompt.StructuredOutputPromptBuilder;
import com.jyong.ai.structured.schema.JsonSchemaGenerator;
import com.jyong.ai.structured.validation.StructuredOutputValidationException;
import com.jyong.ai.structured.validation.StructuredOutputValidator;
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
    private final AiProperties.StructuredOutput structuredConfig;
    private final JsonSchemaGenerator schemaGenerator;
    private final StructuredOutputValidator structuredValidator;
    private final StructuredOutputPromptBuilder promptBuilder;
    private final ObjectMapper objectMapper;

    public OpenAiCompatibleChatService(RestTemplate restTemplate, AiProperties properties,
                                       JsonSchemaGenerator schemaGenerator,
                                       StructuredOutputValidator structuredValidator,
                                       StructuredOutputPromptBuilder promptBuilder,
                                       ObjectMapper objectMapper) {
        this.restTemplate = restTemplate;
        this.config = properties.getOpenaiCompatible();
        this.structuredConfig = properties.getStructuredOutput();
        this.schemaGenerator = schemaGenerator;
        this.structuredValidator = structuredValidator;
        this.promptBuilder = promptBuilder;
        this.objectMapper = objectMapper;
        if (!StringUtils.hasText(config.getApiKey())) {
            throw new IllegalStateException("AI_API_KEY must be configured when ai.provider=openai-compatible");
        }
    }

    @Override
    public ChatResponse chat(String message) {
        return execute(message, null);
    }

    @Override
    public <T> StructuredChatResponse<T> chat(String message, Class<T> responseType) {
        if (!StringUtils.hasText(message)) {
            throw new InvalidStructuredOutputRequestException("message 不能为空");
        }
        if (message.length() > 4000) {
            throw new InvalidStructuredOutputRequestException("message 长度不能超过 4000 个字符");
        }
        JsonNode schema = schemaGenerator.generate(responseType);
        StructuredOutputValidationException lastFailure = null;
        int maxAttempts = structuredConfig.getMaxAttempts();
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            String prompt = attempt == 1
                    ? promptBuilder.initial(message, schema)
                    : promptBuilder.retry(message, schema, lastFailure.getErrorType().name());
            ChatResponse response = execute(prompt, responseFormat(responseType, schema));
            try {
                T data = structuredValidator.parseAndValidate(response.getContent(), responseType, schema);
                return new StructuredChatResponse<>(data, response.getProvider(), response.getModel(), attempt);
            } catch (StructuredOutputValidationException exception) {
                // 只捕获模型内容格式错误；HTTP、鉴权和网络异常由 execute 直接向上抛出，不参与重试。
                lastFailure = exception;
            }
        }
        throw new StructuredOutputException("大模型未返回符合约束的 JSON", maxAttempts, lastFailure);
    }

    private ChatResponse execute(String message, JsonNode responseFormat) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(config.getApiKey());
        ChatCompletionRequest request = new ChatCompletionRequest(
                config.getModel(), Collections.singletonList(new Message("user", message)), responseFormat);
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

    private JsonNode responseFormat(Class<?> responseType, JsonNode schema) {
        StructuredResponseFormat format = structuredConfig.getResponseFormat();
        if (format == StructuredResponseFormat.PROMPT_ONLY) return null;
        com.fasterxml.jackson.databind.node.ObjectNode value = objectMapper.createObjectNode();
        if (format == StructuredResponseFormat.JSON_OBJECT) {
            value.put("type", "json_object");
            return value;
        }
        value.put("type", "json_schema");
        com.fasterxml.jackson.databind.node.ObjectNode descriptor = objectMapper.createObjectNode();
        descriptor.put("name", responseType.getSimpleName());
        descriptor.put("strict", true);
        descriptor.set("schema", schema);
        value.set("json_schema", descriptor);
        return value;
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

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class ChatCompletionRequest {
        private final String model;
        private final List<Message> messages;
        private final JsonNode responseFormat;

        public ChatCompletionRequest(String model, List<Message> messages, JsonNode responseFormat) {
            this.model = model;
            this.messages = messages;
            this.responseFormat = responseFormat;
        }

        public String getModel() {
            return model;
        }

        public List<Message> getMessages() {
            return messages;
        }

        @JsonProperty("response_format")
        public JsonNode getResponseFormat() {
            return responseFormat;
        }
    }

    public static class Message {
        private String role;
        private String content;

        public Message() {
        }

        public Message(String role, String content) {
            this.role = role;
            this.content = content;
        }

        public String getRole() {
            return role;
        }

        public void setRole(String role) {
            this.role = role;
        }

        public String getContent() {
            return content;
        }

        public void setContent(String content) {
            this.content = content;
        }
    }

    public static class ChatCompletionResponse {
        private List<Choice> choices;

        public List<Choice> getChoices() {
            return choices;
        }

        public void setChoices(List<Choice> choices) {
            this.choices = choices;
        }
    }

    public static class Choice {
        private Message message;

        public Message getMessage() {
            return message;
        }

        public void setMessage(Message message) {
            this.message = message;
        }
    }
}
