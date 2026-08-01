package com.jyong.ai.service.impl;

import com.jyong.ai.config.AiProperties;
import com.jyong.ai.exception.AiServiceException;
import com.jyong.ai.model.ChatResponse;
import com.jyong.ai.structured.exception.StructuredOutputException;
import com.jyong.ai.structured.exception.InvalidStructuredOutputRequestException;
import com.jyong.ai.structured.model.StructuredChatResponse;
import com.jyong.ai.structured.model.StructuredResponseFormat;
import com.jyong.ai.structured.prompt.StructuredOutputPromptBuilder;
import com.jyong.ai.structured.schema.JsonSchemaGenerator;
import com.jyong.ai.structured.validation.StructuredOutputValidator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.annotation.JsonCreator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.client.ResourceAccessException;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.io.IOException;
import javax.validation.Validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class OpenAiCompatibleChatServiceTests {

    private MockRestServiceServer server;
    private OpenAiCompatibleChatService service;
    private AiProperties properties;
    private RestTemplate restTemplate;

    @BeforeEach
    void setUp() {
        restTemplate = new RestTemplate();
        server = MockRestServiceServer.bindTo(restTemplate).build();
        properties = new AiProperties();
        properties.getOpenaiCompatible().setBaseUrl("https://example.test/");
        properties.getOpenaiCompatible().setApiKey("secret");
        properties.getOpenaiCompatible().setModel("demo-model");
        service = createService(restTemplate, properties);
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
    void rejectsNullFirstChoiceAsInvalidResponse() {
        server.expect(requestTo("https://example.test/v1/chat/completions"))
                .andRespond(withSuccess("{\"choices\":[null]}", MediaType.APPLICATION_JSON));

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

    @Test
    void distinguishesTimeoutFromOtherNetworkFailure() {
        assertResourceFailure(new SocketTimeoutException("timed out"),
                "UPSTREAM_TIMEOUT", HttpStatus.GATEWAY_TIMEOUT);
        assertResourceFailure(new ConnectException("connection refused"),
                "UPSTREAM_ERROR", HttpStatus.BAD_GATEWAY);
    }

    @Test
    void sendsJsonObjectFormatAndReturnsTypedDataOnFirstAttempt() {
        server.expect(once(), requestTo("https://example.test/v1/chat/completions"))
                .andExpect(jsonPath("$.response_format.type").value("json_object"))
                .andExpect(jsonPath("$.messages[0].content").value(org.hamcrest.Matchers.containsString("JSON Schema")))
                .andRespond(withSuccess(completion("{\"value\":\"ok\"}"), MediaType.APPLICATION_JSON));

        StructuredChatResponse<Result> result = service.chat("生成结果", Result.class);

        assertThat(result.getData().getValue()).isEqualTo("ok");
        assertThat(result.getAttempts()).isEqualTo(1);
        server.verify();
    }

    @Test
    void rejectsOverlongMessageBeforeCallingProvider() {
        String message = new String(new char[4001]).replace('\0', '字');
        assertThatThrownBy(() -> service.chat(message, Result.class))
                .isInstanceOf(InvalidStructuredOutputRequestException.class)
                .hasMessage("message 长度不能超过 4000 个字符");
        server.verify();
    }

    @Test
    void rejectsNonDeserializableTypeBeforeCallingProvider() {
        assertThatThrownBy(() -> service.chat("生成结果", NoCreatorResult.class))
                .isInstanceOf(InvalidStructuredOutputRequestException.class)
                .hasMessageContaining("反序列化");
        server.verify();
    }

    @Test
    void rejectsUnusableJsonCreatorsBeforeCallingProvider() {
        assertThatThrownBy(() -> service.chat("生成结果", DisabledCreatorResult.class))
                .isInstanceOf(InvalidStructuredOutputRequestException.class)
                .hasMessageContaining("反序列化");
        assertThatThrownBy(() -> service.chat("生成结果", UnnamedCreatorResult.class))
                .isInstanceOf(InvalidStructuredOutputRequestException.class)
                .hasMessageContaining("反序列化");
        server.verify();
    }

    @Test
    void retriesInvalidJsonAndThenReturnsValidData() {
        server.expect(once(), requestTo("https://example.test/v1/chat/completions"))
                .andRespond(withSuccess(completion("not json"), MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo("https://example.test/v1/chat/completions"))
                .andExpect(jsonPath("$.messages[0].content").value(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("INVALID_JSON"),
                        org.hamcrest.Matchers.containsString("重新生成完整 JSON"))))
                .andRespond(withSuccess(completion("{\"value\":\"fixed\"}"), MediaType.APPLICATION_JSON));

        StructuredChatResponse<Result> result = service.chat("生成结果", Result.class);

        assertThat(result.getData().getValue()).isEqualTo("fixed");
        assertThat(result.getAttempts()).isEqualTo(2);
        server.verify();
    }

    @Test
    void stopsAfterConfiguredStructuredOutputAttempts() {
        properties.getStructuredOutput().setMaxAttempts(2);
        server.expect(once(), requestTo("https://example.test/v1/chat/completions"))
                .andRespond(withSuccess(completion("bad-1"), MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo("https://example.test/v1/chat/completions"))
                .andRespond(withSuccess(completion("bad-2-secret"), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> service.chat("生成结果", Result.class))
                .isInstanceOf(StructuredOutputException.class)
                .hasMessage("大模型未返回符合约束的 JSON")
                .hasMessageNotContaining("bad-2-secret")
                .extracting("attempts").isEqualTo(2);
        server.verify();
    }

    @Test
    void doesNotRetryUpstreamFailureInStructuredMode() {
        server.expect(once(), requestTo("https://example.test/v1/chat/completions"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> service.chat("生成结果", Result.class))
                .isInstanceOf(AiServiceException.class)
                .extracting("code").isEqualTo("UPSTREAM_AUTH_ERROR");
        server.verify();
    }

    @Test
    void supportsJsonSchemaAndPromptOnlyWireFormats() {
        properties.getStructuredOutput().setResponseFormat(StructuredResponseFormat.JSON_SCHEMA);
        server.expect(once(), requestTo("https://example.test/v1/chat/completions"))
                .andExpect(jsonPath("$.response_format.type").value("json_schema"))
                .andExpect(jsonPath("$.response_format.json_schema.strict").value(true))
                .andRespond(withSuccess(completion("{\"value\":\"schema\"}"), MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo("https://example.test/v1/chat/completions"))
                .andExpect(jsonPath("$.response_format").doesNotExist())
                .andRespond(withSuccess(completion("{\"value\":\"prompt\"}"), MediaType.APPLICATION_JSON));

        assertThat(service.chat("生成", Result.class).getData().getValue()).isEqualTo("schema");
        properties.getStructuredOutput().setResponseFormat(StructuredResponseFormat.PROMPT_ONLY);
        assertThat(service.chat("生成", Result.class).getData().getValue()).isEqualTo("prompt");
        server.verify();
    }

    private void assertResourceFailure(IOException cause, String code, HttpStatus status) {
        RestTemplate failingClient = mock(RestTemplate.class);
        given(failingClient.postForEntity(anyString(), any(), eq(OpenAiCompatibleChatService.ChatCompletionResponse.class)))
                .willThrow(new ResourceAccessException("I/O failure", cause));
        AiProperties properties = new AiProperties();
        properties.getOpenaiCompatible().setApiKey("secret");
        OpenAiCompatibleChatService failingService = createService(failingClient, properties);

        assertThatThrownBy(() -> failingService.chat("hello"))
                .isInstanceOf(AiServiceException.class)
                .satisfies(error -> {
                    AiServiceException exception = (AiServiceException) error;
                    assertThat(exception.getCode()).isEqualTo(code);
                    assertThat(exception.getHttpStatus()).isEqualTo(status);
                });
    }

    private OpenAiCompatibleChatService createService(RestTemplate client, AiProperties config) {
        ObjectMapper mapper = new ObjectMapper();
        return new OpenAiCompatibleChatService(client, config, new JsonSchemaGenerator(mapper),
                new StructuredOutputValidator(mapper, Validation.buildDefaultValidatorFactory().getValidator()),
                new StructuredOutputPromptBuilder(mapper), mapper);
    }

    private String completion(String content) {
        try {
            ObjectMapper mapper = new ObjectMapper();
            com.fasterxml.jackson.databind.node.ObjectNode root = mapper.createObjectNode();
            com.fasterxml.jackson.databind.node.ObjectNode message = mapper.createObjectNode();
            message.put("role", "assistant");
            message.put("content", content);
            com.fasterxml.jackson.databind.node.ObjectNode choice = mapper.createObjectNode();
            choice.set("message", message);
            root.putArray("choices").add(choice);
            return mapper.writeValueAsString(root);
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    public static class Result {
        private String value;
        public String getValue() { return value; }
        public void setValue(String value) { this.value = value; }
    }

    public static class NoCreatorResult {
        private String value;
        public NoCreatorResult(String value) { this.value = value; }
        public String getValue() { return value; }
        public void setValue(String value) { this.value = value; }
    }

    public static class DisabledCreatorResult {
        private String value;
        @JsonCreator(mode = JsonCreator.Mode.DISABLED)
        public DisabledCreatorResult(String value) { this.value = value; }
        public String getValue() { return value; }
        public void setValue(String value) { this.value = value; }
    }

    public static class UnnamedCreatorResult {
        private String first;
        private String second;
        @JsonCreator
        public UnnamedCreatorResult(String first, String second) {
            this.first = first;
            this.second = second;
        }
        public String getFirst() { return first; }
        public void setFirst(String first) { this.first = first; }
        public String getSecond() { return second; }
        public void setSecond(String second) { this.second = second; }
    }

    private void assertCode(String code) {
        assertThatThrownBy(() -> service.chat("hello"))
                .isInstanceOf(AiServiceException.class)
                .extracting("code")
                .isEqualTo(code);
        server.verify();
    }
}
