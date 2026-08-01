package com.jyong.ai.service.impl;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jyong.ai.config.AiProperties;
import com.jyong.ai.exception.AiServiceException;
import com.jyong.ai.model.ChatResponse;
import com.jyong.ai.service.AiChatService;
import com.jyong.ai.streaming.ChatStreamObserver;
import com.jyong.ai.streaming.StreamCancellation;
import com.jyong.ai.streaming.model.AiStreamError;
import com.jyong.ai.streaming.model.ChatStreamChunk;
import com.jyong.ai.streaming.sse.OpenAiSseParser;
import com.jyong.ai.structured.exception.InvalidStructuredOutputRequestException;
import com.jyong.ai.structured.exception.StructuredOutputException;
import com.jyong.ai.structured.model.StructuredChatResponse;
import com.jyong.ai.structured.model.StructuredResponseFormat;
import com.jyong.ai.structured.prompt.StructuredOutputPromptBuilder;
import com.jyong.ai.structured.schema.JsonSchemaGenerator;
import com.jyong.ai.structured.validation.StructuredOutputValidationException;
import com.jyong.ai.structured.validation.StructuredOutputValidator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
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
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
@ConditionalOnProperty(name = "ai.provider", havingValue = "openai-compatible")
public class OpenAiCompatibleChatService implements AiChatService {

    private static final int MAX_NON_SSE_RESPONSE_BYTES = 64 * 1024;

    private final RestTemplate restTemplate;
    private final RestTemplate streamingRestTemplate;
    private final AiProperties.OpenAiCompatible config;
    private final AiProperties.StructuredOutput structuredConfig;
    private final JsonSchemaGenerator schemaGenerator;
    private final StructuredOutputValidator structuredValidator;
    private final StructuredOutputPromptBuilder promptBuilder;
    private final ObjectMapper objectMapper;
    private final OpenAiSseParser sseParser = new OpenAiSseParser();

    public OpenAiCompatibleChatService(@Qualifier("aiRestTemplate") RestTemplate restTemplate,
                                       @Qualifier("aiStreamingRestTemplate") RestTemplate streamingRestTemplate,
                                       AiProperties properties,
                                       JsonSchemaGenerator schemaGenerator,
                                       StructuredOutputValidator structuredValidator,
                                       StructuredOutputPromptBuilder promptBuilder,
                                       ObjectMapper objectMapper) {
        this.restTemplate = restTemplate;
        this.streamingRestTemplate = streamingRestTemplate;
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
    public void chatStream(String message, ChatStreamObserver<ChatResponse> observer) {
        StreamCancellation cancellation = new StreamCancellation();
        AtomicBoolean terminalStarted = new AtomicBoolean(false);
        try {
            observer.onSubscribe(cancellation);
            if (cancellation.isCancelled()) {
                notifyError(observer, cancellation, terminalStarted, "CANCELLED", "请求已取消");
                return;
            }
            observer.onAttemptStart(1);
            if (cancellation.isCancelled()) {
                notifyError(observer, cancellation, terminalStarted, "CANCELLED", "请求已取消");
                return;
            }
            StringBuilder content = new StringBuilder();
            Boolean done = streamingRestTemplate.execute(endpoint(), HttpMethod.POST, request -> {
                if (cancellation.isCancelled()) {
                    throw failure("CANCELLED", "请求已取消", HttpStatus.BAD_GATEWAY, null);
                }
                request.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                request.getHeaders().setAccept(Collections.singletonList(MediaType.TEXT_EVENT_STREAM));
                request.getHeaders().setBearerAuth(config.getApiKey());
                ChatCompletionRequest payload = new ChatCompletionRequest(config.getModel(),
                        Collections.singletonList(new Message("user", message)), null, true);
                objectMapper.writeValue(request.getBody(), payload);
            }, response -> extractTextStream(response, content, observer, cancellation));

            if (cancellation.isCancelled()) {
                notifyError(observer, cancellation, terminalStarted, "CANCELLED", "请求已取消");
                return;
            }
            if (!Boolean.TRUE.equals(done) || content.length() == 0) {
                notifyError(observer, cancellation, terminalStarted,
                        "UPSTREAM_INVALID_RESPONSE", "AI 服务返回了无效响应");
                return;
            }
            if (terminalStarted.compareAndSet(false, true)) {
                if (cancellation.isCancelled()) {
                    notifyReservedError(observer, cancellation, "CANCELLED", "请求已取消");
                    return;
                }
                observer.onComplete(new ChatResponse(content.toString(),
                        "openai-compatible", config.getModel()));
            }
        } catch (AiServiceException exception) {
            notifyError(observer, cancellation, terminalStarted,
                    exception.getCode(), exception.getMessage());
        } catch (HttpStatusCodeException exception) {
            if (exception.getStatusCode() == HttpStatus.UNAUTHORIZED
                    || exception.getStatusCode() == HttpStatus.FORBIDDEN) {
                notifyError(observer, cancellation, terminalStarted,
                        "UPSTREAM_AUTH_ERROR", "AI 服务鉴权失败");
            } else {
                notifyError(observer, cancellation, terminalStarted,
                        "UPSTREAM_ERROR", "AI 服务调用失败");
            }
        } catch (ResourceAccessException exception) {
            if (isTimeout(exception)) {
                notifyError(observer, cancellation, terminalStarted,
                        "UPSTREAM_TIMEOUT", "AI 服务响应超时");
            } else {
                notifyError(observer, cancellation, terminalStarted,
                        "UPSTREAM_ERROR", "AI 服务调用失败");
            }
        } catch (RestClientException exception) {
            notifyError(observer, cancellation, terminalStarted,
                    "UPSTREAM_ERROR", "AI 服务调用失败");
        } catch (RuntimeException exception) {
            // 观察者回调异常通常代表下游已断开；取消上游并只做一次安全通知。
            notifyError(observer, cancellation, terminalStarted,
                    "STREAM_DELIVERY_ERROR", "流式响应发送失败");
        }
    }

    @Override
    public <T> void chatStream(String message, Class<T> responseType,
                               ChatStreamObserver<StructuredChatResponse<T>> observer) {
        StreamCancellation cancellation = new StreamCancellation();
        AtomicBoolean terminalStarted = new AtomicBoolean(false);
        try {
            observer.onSubscribe(cancellation);
            if (cancellation.isCancelled()) {
                notifyError(observer, cancellation, terminalStarted, "CANCELLED", "请求已取消");
                return;
            }
            if (!StringUtils.hasText(message)) {
                throw new InvalidStructuredOutputRequestException("message 不能为空");
            }
            if (message.length() > 4000) {
                throw new InvalidStructuredOutputRequestException("message 长度不能超过 4000 个字符");
            }

            JsonNode schema = schemaGenerator.generate(responseType);
            JsonNode format = responseFormat(responseType, schema);
            StructuredOutputValidationException lastFailure = null;
            int maxAttempts = structuredConfig.getMaxAttempts();
            for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                if (cancellation.isCancelled()) {
                    notifyError(observer, cancellation, terminalStarted, "CANCELLED", "请求已取消");
                    return;
                }
                observer.onAttemptStart(attempt);
                if (cancellation.isCancelled()) {
                    notifyError(observer, cancellation, terminalStarted, "CANCELLED", "请求已取消");
                    return;
                }

                String prompt = attempt == 1
                        ? promptBuilder.initial(message, schema)
                        : promptBuilder.retry(message, schema, lastFailure.getErrorType().name());
                StringBuilder content = new StringBuilder();
                int currentAttempt = attempt;
                Boolean done = streamingRestTemplate.execute(endpoint(), HttpMethod.POST, request -> {
                    if (cancellation.isCancelled()) {
                        throw failure("CANCELLED", "请求已取消", HttpStatus.BAD_GATEWAY, null);
                    }
                    request.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                    request.getHeaders().setAccept(Collections.singletonList(MediaType.TEXT_EVENT_STREAM));
                    request.getHeaders().setBearerAuth(config.getApiKey());
                    ChatCompletionRequest payload = new ChatCompletionRequest(config.getModel(),
                            Collections.singletonList(new Message("user", prompt)), format, true);
                    objectMapper.writeValue(request.getBody(), payload);
                }, response -> extractStructuredStream(response, content, observer,
                        cancellation, currentAttempt));

                if (cancellation.isCancelled()) {
                    notifyError(observer, cancellation, terminalStarted, "CANCELLED", "请求已取消");
                    return;
                }
                if (!Boolean.TRUE.equals(done) || content.length() == 0) {
                    notifyError(observer, cancellation, terminalStarted,
                            "UPSTREAM_INVALID_RESPONSE", "AI 服务返回了无效响应");
                    return;
                }
                T data;
                try {
                    data = structuredValidator.parseAndValidate(content.toString(), responseType, schema);
                } catch (StructuredOutputValidationException exception) {
                    // 只有当前尝试的完整模型内容校验失败才重试；传输和取消错误立即终止。
                    lastFailure = exception;
                    continue;
                }
                if (terminalStarted.compareAndSet(false, true)) {
                    if (cancellation.isCancelled()) {
                        notifyReservedError(observer, cancellation, "CANCELLED", "请求已取消");
                        return;
                    }
                    observer.onComplete(new StructuredChatResponse<>(data,
                            "openai-compatible", config.getModel(), attempt));
                }
                return;
            }
            notifyError(observer, cancellation, terminalStarted,
                    "AI_INVALID_STRUCTURED_OUTPUT", "AI 未返回符合约束的 JSON");
        } catch (InvalidStructuredOutputRequestException exception) {
            notifyError(observer, cancellation, terminalStarted,
                    "INVALID_STRUCTURED_OUTPUT_REQUEST", exception.getMessage());
        } catch (AiServiceException exception) {
            notifyError(observer, cancellation, terminalStarted,
                    exception.getCode(), exception.getMessage());
        } catch (HttpStatusCodeException exception) {
            if (exception.getStatusCode() == HttpStatus.UNAUTHORIZED
                    || exception.getStatusCode() == HttpStatus.FORBIDDEN) {
                notifyError(observer, cancellation, terminalStarted,
                        "UPSTREAM_AUTH_ERROR", "AI 服务鉴权失败");
            } else {
                notifyError(observer, cancellation, terminalStarted,
                        "UPSTREAM_ERROR", "AI 服务调用失败");
            }
        } catch (ResourceAccessException exception) {
            if (isTimeout(exception)) {
                notifyError(observer, cancellation, terminalStarted,
                        "UPSTREAM_TIMEOUT", "AI 服务响应超时");
            } else {
                notifyError(observer, cancellation, terminalStarted,
                        "UPSTREAM_ERROR", "AI 服务调用失败");
            }
        } catch (RestClientException exception) {
            notifyError(observer, cancellation, terminalStarted,
                    "UPSTREAM_ERROR", "AI 服务调用失败");
        } catch (RuntimeException exception) {
            notifyError(observer, cancellation, terminalStarted,
                    "STREAM_DELIVERY_ERROR", "流式响应发送失败");
        }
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

    private void consumeTextDelta(String data, StringBuilder content,
                                  ChatStreamObserver<ChatResponse> observer,
                                  StreamCancellation cancellation) {
        String value = parseDeltaContent(data);
        if (value == null) return;
        content.append(value);
        observer.onDelta(new ChatStreamChunk(value, "openai-compatible", config.getModel(), 1));
        if (cancellation.isCancelled()) {
            throw failure("CANCELLED", "请求已取消", HttpStatus.BAD_GATEWAY, null);
        }
    }

    private String parseDeltaContent(String data) {
        JsonNode root;
        try {
            root = objectMapper.readTree(data);
        } catch (IOException exception) {
            throw failure("UPSTREAM_INVALID_RESPONSE", "AI 服务返回了无效响应",
                    HttpStatus.BAD_GATEWAY, exception);
        }
        if (root == null || !root.isObject()) {
            throw invalidStreamResponse(null);
        }
        if (root.hasNonNull("error")) {
            throw failure("UPSTREAM_ERROR", "AI 服务调用失败", HttpStatus.BAD_GATEWAY, null);
        }
        JsonNode choices = root.get("choices");
        if (choices == null || !choices.isArray() || choices.size() == 0) {
            throw invalidStreamResponse(null);
        }
        JsonNode firstChoice = choices.get(0);
        if (firstChoice == null || !firstChoice.isObject()) {
            throw invalidStreamResponse(null);
        }
        JsonNode delta = firstChoice.get("delta");
        if (delta == null || !delta.isObject()) {
            throw invalidStreamResponse(null);
        }
        JsonNode deltaContent = delta.get("content");
        if (deltaContent == null || deltaContent.isNull()) {
            return null;
        }
        if (!deltaContent.isTextual()) {
            throw invalidStreamResponse(null);
        }
        if (deltaContent.textValue().isEmpty()) {
            return null;
        }
        return deltaContent.textValue();
    }

    private <T> void consumeStructuredDelta(String data, StringBuilder content,
                                             ChatStreamObserver<StructuredChatResponse<T>> observer,
                                             StreamCancellation cancellation, int attempt) {
        String value = parseDeltaContent(data);
        if (value == null) return;
        content.append(value);
        observer.onDelta(new ChatStreamChunk(
                value, "openai-compatible", config.getModel(), attempt));
        if (cancellation.isCancelled()) {
            throw failure("CANCELLED", "请求已取消", HttpStatus.BAD_GATEWAY, null);
        }
    }

    private AiServiceException invalidStreamResponse(Throwable cause) {
        return failure("UPSTREAM_INVALID_RESPONSE", "AI 服务返回了无效响应",
                HttpStatus.BAD_GATEWAY, cause);
    }

    private boolean extractTextStream(org.springframework.http.client.ClientHttpResponse response,
                                      StringBuilder content,
                                      ChatStreamObserver<ChatResponse> observer,
                                      StreamCancellation cancellation) throws IOException {
        MediaType contentType;
        try {
            contentType = response.getHeaders().getContentType();
        } catch (InvalidMediaTypeException exception) {
            throw invalidStreamResponse(exception);
        }
        if (contentType == null || !MediaType.TEXT_EVENT_STREAM.isCompatibleWith(contentType)) {
            rejectNonSseResponse(response.getBody(), cancellation);
        }
        return sseParser.parse(response.getBody(), event ->
                consumeTextDelta(event.getData(), content, observer, cancellation), cancellation);
    }

    private <T> boolean extractStructuredStream(
            org.springframework.http.client.ClientHttpResponse response,
            StringBuilder content,
            ChatStreamObserver<StructuredChatResponse<T>> observer,
            StreamCancellation cancellation,
            int attempt) throws IOException {
        MediaType contentType;
        try {
            contentType = response.getHeaders().getContentType();
        } catch (InvalidMediaTypeException exception) {
            throw invalidStreamResponse(exception);
        }
        if (contentType == null || !MediaType.TEXT_EVENT_STREAM.isCompatibleWith(contentType)) {
            rejectNonSseResponse(response.getBody(), cancellation);
        }
        return sseParser.parse(response.getBody(), event -> consumeStructuredDelta(
                event.getData(), content, observer, cancellation, attempt), cancellation);
    }

    private void rejectNonSseResponse(InputStream input, StreamCancellation cancellation) throws IOException {
        if (input == null) {
            throw invalidStreamResponse(null);
        }
        cancellation.register(input);
        try (InputStream body = input; ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
            byte[] bytes = new byte[4096];
            int read;
            while ((read = body.read(bytes, 0, Math.min(bytes.length,
                    MAX_NON_SSE_RESPONSE_BYTES + 1 - buffer.size()))) != -1) {
                if (buffer.size() + read > MAX_NON_SSE_RESPONSE_BYTES) {
                    throw failure("UPSTREAM_INVALID_RESPONSE", "AI 服务返回了无效响应",
                            HttpStatus.BAD_GATEWAY, null);
                }
                buffer.write(bytes, 0, read);
            }
            JsonNode root;
            try {
                root = objectMapper.readTree(buffer.toByteArray());
            } catch (IOException exception) {
                throw failure("UPSTREAM_INVALID_RESPONSE", "AI 服务返回了无效响应",
                        HttpStatus.BAD_GATEWAY, exception);
            }
            if (root != null && root.isObject() && root.hasNonNull("error")) {
                throw failure("UPSTREAM_ERROR", "AI 服务调用失败", HttpStatus.BAD_GATEWAY, null);
            }
            throw failure("UPSTREAM_INVALID_RESPONSE", "AI 服务返回了无效响应",
                    HttpStatus.BAD_GATEWAY, null);
        } finally {
            cancellation.unregister(input);
        }
    }

    private void notifyError(ChatStreamObserver<?> observer, StreamCancellation cancellation,
                             AtomicBoolean terminalStarted, String code, String message) {
        if (!terminalStarted.compareAndSet(false, true)) {
            cancellation.cancel();
            return;
        }
        boolean cancelled = cancellation.isCancelled();
        cancellation.cancel();
        notifyReservedError(observer, cancellation,
                cancelled ? "CANCELLED" : code,
                cancelled ? "请求已取消" : message);
    }

    private void notifyReservedError(ChatStreamObserver<?> observer, StreamCancellation cancellation,
                                     String code, String message) {
        cancellation.cancel();
        try {
            observer.onError(new AiStreamError(code, message));
        } catch (RuntimeException ignored) {
            // 下游错误回调也可能失败；取消已经生效，不能再次通知或向上抛出造成双重错误。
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

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class ChatCompletionRequest {
        private final String model;
        private final List<Message> messages;
        private final JsonNode responseFormat;
        private final Boolean stream;

        public ChatCompletionRequest(String model, List<Message> messages, JsonNode responseFormat) {
            this(model, messages, responseFormat, null);
        }

        public ChatCompletionRequest(String model, List<Message> messages, JsonNode responseFormat,
                                     Boolean stream) {
            this.model = model;
            this.messages = messages;
            this.responseFormat = responseFormat;
            this.stream = stream;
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

        public Boolean getStream() {
            return stream;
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
