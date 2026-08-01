package com.jyong.ai.service.impl;

import com.jyong.ai.config.AiProperties;
import com.jyong.ai.exception.AiServiceException;
import com.jyong.ai.model.ChatResponse;
import com.jyong.ai.streaming.ChatStreamObserver;
import com.jyong.ai.streaming.StreamCancellation;
import com.jyong.ai.streaming.model.AiStreamError;
import com.jyong.ai.streaming.model.ChatStreamChunk;
import com.jyong.ai.structured.exception.StructuredOutputException;
import com.jyong.ai.structured.exception.InvalidStructuredOutputRequestException;
import com.jyong.ai.structured.model.StructuredChatResponse;
import com.jyong.ai.structured.model.StructuredResponseFormat;
import com.jyong.ai.structured.prompt.StructuredOutputPromptBuilder;
import com.jyong.ai.structured.schema.JsonSchemaGenerator;
import com.jyong.ai.structured.validation.StructuredOutputErrorType;
import com.jyong.ai.structured.validation.StructuredOutputValidationException;
import com.jyong.ai.structured.validation.StructuredOutputValidator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.annotation.JsonCreator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.client.ResourceAccessException;

import java.net.ConnectException;
import java.net.URI;
import java.net.SocketTimeoutException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import javax.validation.Validation;
import javax.validation.constraints.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;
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
                .andExpect(jsonPath("$.stream").doesNotExist())
                .andExpect(content().json("{\"model\":\"demo-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hello\"}]}"))
                .andRespond(withSuccess("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"world\"},\"finish_reason\":\"stop\",\"index\":0}]}", MediaType.APPLICATION_JSON));

        ChatResponse response = service.chat("hello");

        assertThat(response.getContent()).isEqualTo("world");
        assertThat(response.getProvider()).isEqualTo("openai-compatible");
        assertThat(response.getModel()).isEqualTo("demo-model");
        server.verify();
    }

    @Test
    void streamsOrderedDeltasAndCompletesWithTheirConcatenation() throws Exception {
        TrackingResponse response = TrackingResponse.sse(
                "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{\"content\":\"你\"}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{\"content\":\"好\"}}]}\n\n"
                        + "data: [DONE]\n\n");
        TrackingExchange exchange = new TrackingExchange(response);
        OpenAiCompatibleChatService streamingService = createService(
                restTemplate, new RestTemplate(exchange), properties);
        RecordingObserver observer = new RecordingObserver();

        streamingService.chatStream("hello", observer);

        JsonNode request = new ObjectMapper().readTree(exchange.request.body.toByteArray());
        assertThat(exchange.request.uri.toString())
                .isEqualTo("https://example.test/v1/chat/completions");
        assertThat(exchange.request.method).isEqualTo(HttpMethod.POST);
        assertThat(exchange.request.headers.getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer secret");
        assertThat(request.path("stream").asBoolean()).isTrue();
        assertThat(request.path("model").asText()).isEqualTo("demo-model");
        assertThat(request.path("messages").get(0).path("content").asText()).isEqualTo("hello");
        assertThat(observer.attempts).containsExactly(1);
        assertThat(observer.deltaContents()).containsExactly("你", "好");
        assertThat(observer.completed.getContent()).isEqualTo("你好");
        assertThat(observer.completed.getProvider()).isEqualTo("openai-compatible");
        assertThat(observer.completed.getModel()).isEqualTo("demo-model");
        assertThat(observer.errors).isEmpty();
        assertThat(response.closed).isTrue();
        assertThat(response.body.closed).isTrue();
    }

    @Test
    void reportsInvalidResponseForDoneWithoutContentAndClosesResources() {
        TrackingResponse response = TrackingResponse.sse(
                "data: {\"choices\":[{\"delta\":{\"content\":\"\"}}]}\n\n"
                        + "data: [DONE]\n\n");
        RecordingObserver observer = stream(response);

        assertSingleError(observer, "UPSTREAM_INVALID_RESPONSE", "AI 服务返回了无效响应");
        assertThat(response.closed).isTrue();
        assertThat(response.body.closed).isTrue();
    }

    @Test
    void reportsInvalidResponseForEarlyEofAndMalformedDelta() {
        TrackingResponse eof = TrackingResponse.sse(
                "data: {\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}\n\n");
        RecordingObserver eofObserver = stream(eof);
        assertSingleError(eofObserver, "UPSTREAM_INVALID_RESPONSE", "AI 服务返回了无效响应");
        assertThat(eof.closed).isTrue();
        assertThat(eof.body.closed).isTrue();

        TrackingResponse malformed = TrackingResponse.sse("data: {not-json}\n\ndata: [DONE]\n\n");
        RecordingObserver malformedObserver = stream(malformed);
        assertSingleError(malformedObserver, "UPSTREAM_INVALID_RESPONSE", "AI 服务返回了无效响应");
        assertThat(malformed.closed).isTrue();
        assertThat(malformed.body.closed).isTrue();
    }

    @Test
    void treatsNullChoiceAsInvalidResponseInsteadOfCallbackFailure() {
        TrackingResponse response = TrackingResponse.sse(
                "data: {\"choices\":[null]}\n\ndata: [DONE]\n\n");

        RecordingObserver observer = stream(response);

        assertSingleError(observer, "UPSTREAM_INVALID_RESPONSE", "AI 服务返回了无效响应");
        assertThat(response.closed).isTrue();
        assertThat(response.body.closed).isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("malformedDeltaEvents")
    void rejectsMalformedDeltaShapeAfterValidContent(String description, String malformedEvent) {
        TrackingResponse response = TrackingResponse.sse(
                "data: {\"choices\":[{\"delta\":{\"content\":\"valid\"}}]}\n\n"
                        + "data: " + malformedEvent + "\n\n"
                        + "data: [DONE]\n\n");

        RecordingObserver observer = stream(response);

        assertThat(observer.deltaContents()).containsExactly("valid");
        assertSingleError(observer, "UPSTREAM_INVALID_RESPONSE", "AI 服务返回了无效响应");
        assertThat(response.closed).isTrue();
        assertThat(response.body.closed).isTrue();
    }

    @Test
    void acceptsMissingNullAndEmptyContentAsEmptyDeltasWhenOtherContentExists() {
        TrackingResponse response = TrackingResponse.sse(
                "data: {\"choices\":[{\"delta\":{\"content\":\"valid\"}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{\"content\":null}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{\"content\":\"\"}}]}\n\n"
                        + "data: [DONE]\n\n");

        RecordingObserver observer = stream(response);

        assertThat(observer.errors).isEmpty();
        assertThat(observer.deltaContents()).containsExactly("valid");
        assertThat(observer.completed.getContent()).isEqualTo("valid");
    }

    private static Stream<Arguments> malformedDeltaEvents() {
        return Stream.of(
                Arguments.of("root array", "[]"),
                Arguments.of("root scalar", "\"scalar\""),
                Arguments.of("missing choices", "{}"),
                Arguments.of("choices object", "{\"choices\":{}}"),
                Arguments.of("empty choices", "{\"choices\":[]}"),
                Arguments.of("null first choice", "{\"choices\":[null]}"),
                Arguments.of("scalar first choice", "{\"choices\":[1]}"),
                Arguments.of("missing delta", "{\"choices\":[{}]}"),
                Arguments.of("null delta", "{\"choices\":[{\"delta\":null}]}"),
                Arguments.of("scalar delta", "{\"choices\":[{\"delta\":1}]}"),
                Arguments.of("numeric content", "{\"choices\":[{\"delta\":{\"content\":1}}]}"),
                Arguments.of("object content", "{\"choices\":[{\"delta\":{\"content\":{}}}]}"),
                Arguments.of("array content", "{\"choices\":[{\"delta\":{\"content\":[]}}]}")
        );
    }

    @Test
    void mapsHttpAndUpstreamErrorObjectsWithoutLeakingDetails() {
        TrackingResponse unauthorized = TrackingResponse.http(
                HttpStatus.UNAUTHORIZED, "upstream secret authorization detail");
        RecordingObserver unauthorizedObserver = stream(unauthorized);
        assertSingleError(unauthorizedObserver, "UPSTREAM_AUTH_ERROR", "AI 服务鉴权失败");
        assertThat(unauthorizedObserver.errors.get(0).getMessage()).doesNotContain("secret");
        assertThat(unauthorized.closed).isTrue();
        assertThat(unauthorized.body.closed).isTrue();

        TrackingResponse serverError = TrackingResponse.http(
                HttpStatus.INTERNAL_SERVER_ERROR, "private provider failure");
        RecordingObserver serverErrorObserver = stream(serverError);
        assertSingleError(serverErrorObserver, "UPSTREAM_ERROR", "AI 服务调用失败");
        assertThat(serverError.closed).isTrue();
        assertThat(serverError.body.closed).isTrue();

        TrackingResponse errorObject = TrackingResponse.sse(
                "data: {\"error\":{\"type\":\"server_error\",\"message\":\"private model detail\"}}\n\n");
        RecordingObserver errorObserver = stream(errorObject);
        assertSingleError(errorObserver, "UPSTREAM_ERROR", "AI 服务调用失败");
        assertThat(errorObserver.errors.get(0).getMessage()).doesNotContain("private model detail");
        assertThat(errorObject.closed).isTrue();
        assertThat(errorObject.body.closed).isTrue();
    }

    @Test
    void mapsJsonErrorObjectFromNonSseHttp200AndClosesResources() {
        TrackingResponse response = TrackingResponse.http(HttpStatus.OK,
                "{\"error\":{\"type\":\"server_error\",\"message\":\"private JSON detail\"}}");

        RecordingObserver observer = stream(response);

        assertSingleError(observer, "UPSTREAM_ERROR", "AI 服务调用失败");
        assertThat(observer.errors.get(0).getMessage()).doesNotContain("private JSON detail");
        assertThat(response.closed).isTrue();
        assertThat(response.body.closed).isTrue();
    }

    @Test
    void stopsReadingOversizedNonSseBodyAtTheConfiguredSafetyBoundary() {
        byte[] oversized = new byte[100 * 1024];
        CountingInputStream input = new CountingInputStream(oversized);
        TrackingResponse response = TrackingResponse.json(input);

        RecordingObserver observer = stream(response);

        assertSingleError(observer, "UPSTREAM_INVALID_RESPONSE", "AI 服务返回了无效响应");
        assertThat(input.bytesRead.get()).isLessThanOrEqualTo(64 * 1024 + 1);
        assertThat(input.closed.get()).isTrue();
        assertThat(response.closed).isTrue();
    }

    @Test
    void treatsMissingNonSseBodyAsInvalidResponse() {
        TrackingResponse response = TrackingResponse.emptyJson();

        RecordingObserver observer = stream(response);

        assertSingleError(observer, "UPSTREAM_INVALID_RESPONSE", "AI 服务返回了无效响应");
        assertThat(response.closed).isTrue();
    }

    @Test
    void mapsMalformedResponseContentTypeToInvalidResponse() {
        TrackingResponse response = TrackingResponse.malformedContentType(
                "{\"error\":{}}", "not a media type");

        RecordingObserver observer = stream(response);

        assertSingleError(observer, "UPSTREAM_INVALID_RESPONSE", "AI 服务返回了无效响应");
        assertThat(response.closed).isTrue();
        assertThat(response.body.closed).isTrue();
    }

    @Test
    void acceptsAndParsesNonSseBodyAtExactSafetyBoundary() {
        String prefix = "{\"error\":{\"padding\":\"";
        String suffix = "\"}}";
        int paddingLength = 64 * 1024
                - prefix.getBytes(StandardCharsets.UTF_8).length
                - suffix.getBytes(StandardCharsets.UTF_8).length;
        String padding = new String(new char[paddingLength]).replace('\0', 'x');
        byte[] body = (prefix + padding + suffix).getBytes(StandardCharsets.UTF_8);
        CountingInputStream input = new CountingInputStream(body);
        TrackingResponse response = TrackingResponse.json(input);

        RecordingObserver observer = stream(response);

        assertThat(body).hasSize(64 * 1024);
        assertSingleError(observer, "UPSTREAM_ERROR", "AI 服务调用失败");
        assertThat(input.bytesRead.get()).isEqualTo(64 * 1024);
        assertThat(input.closed.get()).isTrue();
        assertThat(response.closed).isTrue();
    }

    @Test
    void classifiesConnectionAndReadTimeoutFailuresOnceWithoutThrowing() {
        assertStreamResourceFailure(new ConnectException("connection refused"),
                "UPSTREAM_ERROR", "AI 服务调用失败");
        assertStreamResourceFailure(new SocketTimeoutException("private timeout detail"),
                "UPSTREAM_TIMEOUT", "AI 服务响应超时");
    }

    @Test
    void classifiesBodyReadFailuresAndClosesTheResponse() {
        ReadFailureInputStream timeoutInput = new ReadFailureInputStream(
                new SocketTimeoutException("private read timeout"));
        TrackingResponse timeoutResponse = TrackingResponse.sse(timeoutInput);
        assertSingleError(stream(timeoutResponse), "UPSTREAM_TIMEOUT", "AI 服务响应超时");
        assertThat(timeoutResponse.closed).isTrue();
        assertThat(timeoutInput.closed.get()).isTrue();

        ReadFailureInputStream networkInput = new ReadFailureInputStream(
                new IOException("private read failure"));
        TrackingResponse networkResponse = TrackingResponse.sse(networkInput);
        assertSingleError(stream(networkResponse), "UPSTREAM_ERROR", "AI 服务调用失败");
        assertThat(networkResponse.closed).isTrue();
        assertThat(networkInput.closed.get()).isTrue();
    }

    @Test
    void cancellationClosesTheActualBlockingResponseAndReturnsOnce() throws Exception {
        BlockingInputStream input = new BlockingInputStream();
        TrackingResponse response = TrackingResponse.sse(input);
        TrackingExchange exchange = new TrackingExchange(response);
        OpenAiCompatibleChatService streamingService = createService(
                restTemplate, new RestTemplate(exchange), properties);
        RecordingObserver observer = new RecordingObserver();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> call = executor.submit(() -> streamingService.chatStream("hello", observer));
            assertThat(observer.subscribed.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(input.readStarted.await(2, TimeUnit.SECONDS)).isTrue();

            observer.cancellation.cancel();

            call.get(2, TimeUnit.SECONDS);
            assertSingleError(observer, "CANCELLED", "请求已取消");
            assertThat(response.closed).isTrue();
            assertThat(input.closed.get()).isTrue();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void cancellationClosesBlockingNonSseBodyAndWinsOverReadFailure() throws Exception {
        BlockingInputStream input = new BlockingInputStream();
        TrackingResponse response = TrackingResponse.json(input);
        TrackingExchange exchange = new TrackingExchange(response);
        OpenAiCompatibleChatService streamingService = createService(
                restTemplate, new RestTemplate(exchange), properties);
        RecordingObserver observer = new RecordingObserver();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> call = executor.submit(() -> streamingService.chatStream("hello", observer));
            assertThat(observer.subscribed.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(input.readStarted.await(2, TimeUnit.SECONDS)).isTrue();

            observer.cancellation.cancel();

            call.get(2, TimeUnit.SECONDS);
            assertSingleError(observer, "CANCELLED", "请求已取消");
            assertThat(response.closed).isTrue();
            assertThat(input.closed.get()).isTrue();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void cancellationDuringRequestCreationWinsOverResourceAccessTimeout() {
        RecordingObserver observer = new RecordingObserver();
        RestTemplate failingClient = new RestTemplate((uri, method) -> {
            observer.cancellation.cancel();
            throw new SocketTimeoutException("private request creation timeout");
        });
        OpenAiCompatibleChatService failingService = createService(restTemplate, failingClient, properties);

        assertThatCode(() -> failingService.chatStream("hello", observer)).doesNotThrowAnyException();

        assertSingleError(observer, "CANCELLED", "请求已取消");
    }

    @Test
    void cancellationWhileWaitingForResponseWinsOverHttpFailure() {
        RecordingObserver observer = new RecordingObserver();
        TrackingResponse response = TrackingResponse.http(
                HttpStatus.INTERNAL_SERVER_ERROR, "private upstream failure");
        RestTemplate failingClient = new RestTemplate((uri, method) ->
                new TrackingRequest(uri, method, response) {
                    @Override
                    public ClientHttpResponse execute() {
                        observer.cancellation.cancel();
                        return response;
                    }
                });
        OpenAiCompatibleChatService failingService = createService(restTemplate, failingClient, properties);

        assertThatCode(() -> failingService.chatStream("hello", observer)).doesNotThrowAnyException();

        assertSingleError(observer, "CANCELLED", "请求已取消");
        assertThat(response.closed).isTrue();
        assertThat(response.body.closed).isTrue();
    }

    @Test
    void cancellationFromAttemptStartDoesNotCreateAnUpstreamRequest() {
        TrackingExchange exchange = new TrackingExchange(TrackingResponse.sse("data: [DONE]\n\n"));
        OpenAiCompatibleChatService streamingService = createService(restTemplate,
                new RestTemplate(exchange), properties);
        AtomicReference<StreamCancellation> handle = new AtomicReference<>();
        List<AiStreamError> errors = new ArrayList<>();
        ChatStreamObserver<ChatResponse> observer = cancellingObserver(handle, errors, true);

        streamingService.chatStream("hello", observer);

        assertThat(exchange.request).isNull();
        assertThat(errors).extracting(AiStreamError::getCode).containsExactly("CANCELLED");
    }

    @Test
    void cancellationBeforeRequestCallbackDoesNotWriteOrExecuteTheRequest() {
        AtomicReference<StreamCancellation> handle = new AtomicReference<>();
        List<AiStreamError> errors = new ArrayList<>();
        CancelBeforeCallbackExchange exchange = new CancelBeforeCallbackExchange(
                TrackingResponse.sse("data: [DONE]\n\n"), handle);
        OpenAiCompatibleChatService streamingService = createService(restTemplate,
                new RestTemplate(exchange), properties);

        streamingService.chatStream("hello", cancellingObserver(handle, errors, false));

        assertThat(exchange.request.body.size()).isZero();
        assertThat(exchange.request.executed).isFalse();
        assertThat(errors).extracting(AiStreamError::getCode).containsExactly("CANCELLED");
    }

    @Test
    void doesNotThrowOrNotifyTwiceWhenErrorCallbackFails() {
        TrackingResponse response = TrackingResponse.sse("data: {not-json}\n\n");
        OpenAiCompatibleChatService streamingService = createService(restTemplate,
                new RestTemplate(new TrackingExchange(response)), properties);
        AtomicInteger errorCalls = new AtomicInteger();
        ChatStreamObserver<ChatResponse> observer = new ChatStreamObserver<ChatResponse>() {
            @Override
            public void onSubscribe(StreamCancellation cancellation) { }
            @Override
            public void onAttemptStart(int attempt) { }
            @Override
            public void onDelta(ChatStreamChunk chunk) { }
            @Override
            public void onComplete(ChatResponse completed) { }
            @Override
            public void onError(AiStreamError error) {
                errorCalls.incrementAndGet();
                throw new IllegalStateException("downstream disconnected");
            }
        };

        assertThatCode(() -> streamingService.chatStream("hello", observer)).doesNotThrowAnyException();

        assertThat(errorCalls).hasValue(1);
        assertThat(response.closed).isTrue();
        assertThat(response.body.closed).isTrue();
    }

    @Test
    void doesNotSendErrorAfterCompleteCallbackHasAlreadyStarted() {
        TrackingResponse response = TrackingResponse.sse(
                "data: {\"choices\":[{\"delta\":{\"content\":\"done\"}}]}\n\n"
                        + "data: [DONE]\n\n");
        OpenAiCompatibleChatService streamingService = createService(restTemplate,
                new RestTemplate(new TrackingExchange(response)), properties);
        AtomicInteger completeCalls = new AtomicInteger();
        AtomicInteger errorCalls = new AtomicInteger();
        ChatStreamObserver<ChatResponse> observer = new ChatStreamObserver<ChatResponse>() {
            @Override
            public void onSubscribe(StreamCancellation cancellation) { }
            @Override
            public void onAttemptStart(int attempt) { }
            @Override
            public void onDelta(ChatStreamChunk chunk) { }
            @Override
            public void onComplete(ChatResponse completed) {
                completeCalls.incrementAndGet();
                throw new IllegalStateException("downstream completed then disconnected");
            }
            @Override
            public void onError(AiStreamError error) {
                errorCalls.incrementAndGet();
            }
        };

        assertThatCode(() -> streamingService.chatStream("hello", observer)).doesNotThrowAnyException();

        assertThat(completeCalls).hasValue(1);
        assertThat(errorCalls).hasValue(0);
        assertThat(response.closed).isTrue();
        assertThat(response.body.closed).isTrue();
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

    @Test
    void streamsStructuredJsonAcrossTokenBoundariesAndCompletesWithValidatedData() throws Exception {
        TrackingResponse response = structuredSse("{\"val", "ue\":\"", "ok\"}");
        SequencedTrackingExchange exchange = new SequencedTrackingExchange(response);
        OpenAiCompatibleChatService streamingService = createService(
                restTemplate, new RestTemplate(exchange), properties);
        StructuredRecordingObserver<Result> observer = new StructuredRecordingObserver<>();

        streamingService.chatStream("生成结果", Result.class, observer);

        JsonNode request = new ObjectMapper().readTree(exchange.requests.get(0).body.toByteArray());
        assertThat(request.path("stream").asBoolean()).isTrue();
        assertThat(request.path("response_format").path("type").asText()).isEqualTo("json_object");
        assertThat(request.path("messages").get(0).path("content").asText()).contains("JSON Schema");
        assertThat(observer.attempts).containsExactly(1);
        assertThat(observer.deltaContents()).containsExactly("{\"val", "ue\":\"", "ok\"}");
        assertThat(observer.deltas).extracting(ChatStreamChunk::getAttempt).containsExactly(1, 1, 1);
        assertThat(observer.completed.getData().getValue()).isEqualTo("ok");
        assertThat(observer.completed.getAttempts()).isEqualTo(1);
        assertThat(observer.errors).isEmpty();
        assertThat(response.closed).isTrue();
        assertThat(response.body.closed).isTrue();
    }

    @Test
    void retriesOnlyInvalidStructuredContentWithIndependentAttemptBuffers() throws Exception {
        TrackingResponse invalid = structuredSse("not ", "json-private");
        TrackingResponse valid = structuredSse("{\"value\":", "\"fixed\"}");
        SequencedTrackingExchange exchange = new SequencedTrackingExchange(invalid, valid);
        OpenAiCompatibleChatService streamingService = createService(
                restTemplate, new RestTemplate(exchange), properties);
        StructuredRecordingObserver<Result> observer = new StructuredRecordingObserver<>();

        streamingService.chatStream("生成结果", Result.class, observer);

        assertThat(observer.attempts).containsExactly(1, 2);
        assertThat(observer.deltaContents()).containsExactly(
                "not ", "json-private", "{\"value\":", "\"fixed\"}");
        assertThat(observer.deltas).extracting(ChatStreamChunk::getAttempt).containsExactly(1, 1, 2, 2);
        assertThat(observer.completed.getData().getValue()).isEqualTo("fixed");
        assertThat(observer.completed.getAttempts()).isEqualTo(2);
        assertThat(observer.errors).isEmpty();
        assertThat(exchange.requests).hasSize(2);
        JsonNode firstRequest = requestJson(exchange.requests.get(0));
        JsonNode retryRequest = requestJson(exchange.requests.get(1));
        assertThat(retryRequest.path("response_format"))
                .isEqualTo(firstRequest.path("response_format"));
        String firstPrompt = firstRequest.path("messages").get(0).path("content").asText();
        String retryPrompt = retryRequest.path("messages").get(0).path("content").asText();
        assertThat(schemaText(retryPrompt)).isEqualTo(schemaText(firstPrompt));
        assertThat(retryPrompt)
                .contains("INVALID_JSON", "重新生成完整 JSON")
                .doesNotContain("json-private");
    }

    @Test
    void retriesUnknownFieldsAndBeanValidationWithTheSameSchema() throws Exception {
        TrackingResponse unknownField = structuredSse("{\"value\":\"ok\",\"private\":\"raw\"}");
        TrackingResponse beanInvalid = structuredSse("{\"value\":\"wrong\"}");
        TrackingResponse valid = structuredSse("{\"value\":\"ok\"}");
        SequencedTrackingExchange exchange = new SequencedTrackingExchange(
                unknownField, beanInvalid, valid);
        OpenAiCompatibleChatService streamingService = createService(
                restTemplate, new RestTemplate(exchange), properties);
        StructuredRecordingObserver<PatternResult> observer = new StructuredRecordingObserver<>();

        streamingService.chatStream("生成校验结果", PatternResult.class, observer);

        assertThat(observer.attempts).containsExactly(1, 2, 3);
        assertThat(observer.completed.getData().getValue()).isEqualTo("ok");
        assertThat(observer.completed.getAttempts()).isEqualTo(3);
        JsonNode firstRequest = requestJson(exchange.requests.get(0));
        JsonNode secondRequest = requestJson(exchange.requests.get(1));
        JsonNode thirdRequest = requestJson(exchange.requests.get(2));
        assertThat(secondRequest.path("messages").get(0).path("content").asText())
                .contains("UNKNOWN_FIELD").doesNotContain("private", "raw");
        assertThat(thirdRequest.path("messages").get(0).path("content").asText())
                .contains("BEAN_VALIDATION").doesNotContain("wrong");
        assertThat(secondRequest.path("response_format")).isEqualTo(firstRequest.path("response_format"));
        assertThat(thirdRequest.path("response_format")).isEqualTo(firstRequest.path("response_format"));
    }

    @Test
    void reportsOneSafeErrorWithoutUnvalidatedDataWhenStructuredRetriesAreExhausted() {
        properties.getStructuredOutput().setMaxAttempts(2);
        TrackingResponse first = structuredSse("bad-first-private");
        TrackingResponse second = structuredSse("bad-second-private");
        SequencedTrackingExchange exchange = new SequencedTrackingExchange(first, second);
        OpenAiCompatibleChatService streamingService = createService(
                restTemplate, new RestTemplate(exchange), properties);
        StructuredRecordingObserver<Result> observer = new StructuredRecordingObserver<>();

        assertThatCode(() -> streamingService.chatStream("生成结果", Result.class, observer))
                .doesNotThrowAnyException();

        assertThat(observer.attempts).containsExactly(1, 2);
        assertThat(observer.completed).isNull();
        assertThat(observer.errors).hasSize(1);
        assertThat(observer.errors.get(0).getCode()).isEqualTo("AI_INVALID_STRUCTURED_OUTPUT");
        assertThat(observer.errors.get(0).getMessage())
                .isEqualTo("AI 未返回符合约束的 JSON")
                .doesNotContain("bad-first-private", "bad-second-private");
        assertThat(exchange.requests).hasSize(2);
    }

    @Test
    void doesNotRetryStructuredStreamUpstreamFailures() {
        TrackingResponse response = TrackingResponse.http(
                HttpStatus.INTERNAL_SERVER_ERROR, "private upstream structured detail");
        SequencedTrackingExchange exchange = new SequencedTrackingExchange(response);
        OpenAiCompatibleChatService streamingService = createService(
                restTemplate, new RestTemplate(exchange), properties);
        StructuredRecordingObserver<Result> observer = new StructuredRecordingObserver<>();

        streamingService.chatStream("生成结果", Result.class, observer);

        assertThat(observer.attempts).containsExactly(1);
        assertThat(observer.completed).isNull();
        assertThat(observer.errors).extracting(AiStreamError::getCode).containsExactly("UPSTREAM_ERROR");
        assertThat(observer.errors.get(0).getMessage()).doesNotContain("private upstream structured detail");
        assertThat(exchange.requests).hasSize(1);
    }

    @Test
    void structuredStreamResourceAccessFailureTerminatesSafelyWithoutRetry() {
        AtomicInteger requests = new AtomicInteger();
        RestTemplate failingClient = new RestTemplate((uri, method) -> {
            requests.incrementAndGet();
            throw new ConnectException("private structured connection detail");
        });
        OpenAiCompatibleChatService streamingService = createService(
                restTemplate, failingClient, properties);
        StructuredRecordingObserver<Result> observer = new StructuredRecordingObserver<>();

        streamingService.chatStream("生成结果", Result.class, observer);

        assertStructuredSingleError(observer, "UPSTREAM_ERROR", "AI 服务调用失败");
        assertThat(observer.attempts).containsExactly(1);
        assertThat(requests).hasValue(1);
    }

    @Test
    void structuredStreamBodyReadFailureTerminatesSafelyWithoutRetry() {
        ReadFailureInputStream input = new ReadFailureInputStream(
                new IOException("private structured body detail"));
        TrackingResponse response = TrackingResponse.sse(input);
        SequencedTrackingExchange exchange = new SequencedTrackingExchange(response);
        OpenAiCompatibleChatService streamingService = createService(
                restTemplate, new RestTemplate(exchange), properties);
        StructuredRecordingObserver<Result> observer = new StructuredRecordingObserver<>();

        streamingService.chatStream("生成结果", Result.class, observer);

        assertStructuredSingleError(observer, "UPSTREAM_ERROR", "AI 服务调用失败");
        assertThat(observer.attempts).containsExactly(1);
        assertThat(exchange.requests).hasSize(1);
        assertThat(response.closed).isTrue();
        assertThat(input.closed.get()).isTrue();
    }

    @Test
    void structuredStreamEarlyEofTerminatesSafelyWithoutRetry() {
        TrackingResponse response = TrackingResponse.sse(
                "data: {\"choices\":[{\"delta\":{\"content\":\"{\\\"value\\\":\"}}]}\n\n");
        SequencedTrackingExchange exchange = new SequencedTrackingExchange(response);
        OpenAiCompatibleChatService streamingService = createService(
                restTemplate, new RestTemplate(exchange), properties);
        StructuredRecordingObserver<Result> observer = new StructuredRecordingObserver<>();

        streamingService.chatStream("生成结果", Result.class, observer);

        assertStructuredSingleError(observer,
                "UPSTREAM_INVALID_RESPONSE", "AI 服务返回了无效响应");
        assertThat(observer.attempts).containsExactly(1);
        assertThat(exchange.requests).hasSize(1);
        assertThat(response.closed).isTrue();
        assertThat(response.body.closed).isTrue();
    }

    @Test
    void structuredStreamUsesJsonSchemaAndPromptOnlyWireFormats() throws Exception {
        TrackingResponse jsonSchemaResponse = structuredSse("{\"value\":\"schema\"}");
        TrackingResponse promptOnlyResponse = structuredSse("{\"value\":\"prompt\"}");
        SequencedTrackingExchange exchange = new SequencedTrackingExchange(
                jsonSchemaResponse, promptOnlyResponse);
        OpenAiCompatibleChatService streamingService = createService(
                restTemplate, new RestTemplate(exchange), properties);

        properties.getStructuredOutput().setResponseFormat(StructuredResponseFormat.JSON_SCHEMA);
        StructuredRecordingObserver<Result> schemaObserver = new StructuredRecordingObserver<>();
        streamingService.chatStream("生成", Result.class, schemaObserver);

        properties.getStructuredOutput().setResponseFormat(StructuredResponseFormat.PROMPT_ONLY);
        StructuredRecordingObserver<Result> promptObserver = new StructuredRecordingObserver<>();
        streamingService.chatStream("生成", Result.class, promptObserver);

        JsonNode schemaRequest = requestJson(exchange.requests.get(0));
        JsonNode responseFormat = schemaRequest.path("response_format");
        assertThat(responseFormat.path("type").asText()).isEqualTo("json_schema");
        assertThat(responseFormat.path("json_schema").path("strict").asBoolean()).isTrue();
        assertThat(responseFormat.path("json_schema").path("schema").path("$schema").asText())
                .isEqualTo("https://json-schema.org/draft/2020-12/schema");
        assertThat(responseFormat.path("json_schema").path("schema").path("$defs")
                .path(Result.class.getName()).path("properties").path("value").path("type").asText())
                .isEqualTo("string");
        assertThat(requestJson(exchange.requests.get(1)).has("response_format")).isFalse();
        assertThat(schemaObserver.completed.getData().getValue()).isEqualTo("schema");
        assertThat(promptObserver.completed.getData().getValue()).isEqualTo("prompt");
    }

    @Test
    void structuredCancellationBeforeSubscribeAttemptAndDeltaNeverRetriesOrCompletes() {
        assertStructuredCancellationAt(0, 0);
        assertStructuredCancellationAt(1, 0);
        assertStructuredCancellationAt(2, 1);
    }

    @Test
    void structuredCancellationAtRetryAttemptStartInvalidatesFirstAttemptWithoutSecondRequest() {
        TrackingResponse invalid = structuredSse("not-json");
        SequencedTrackingExchange exchange = new SequencedTrackingExchange(invalid);
        OpenAiCompatibleChatService streamingService = createService(
                restTemplate, new RestTemplate(exchange), properties);
        StructuredRecordingObserver<Result> observer = new StructuredRecordingObserver<Result>() {
            @Override
            public void onAttemptStart(int attempt) {
                super.onAttemptStart(attempt);
                if (attempt == 2) cancellation.cancel();
            }
        };

        streamingService.chatStream("生成结果", Result.class, observer);

        assertThat(observer.attempts).containsExactly(1, 2);
        assertThat(observer.completed).isNull();
        assertThat(observer.errors).extracting(AiStreamError::getCode).containsExactly("CANCELLED");
        assertThat(exchange.requests).hasSize(1);
    }

    @Test
    void structuredObserverCallbackFailuresAreContainedAndTerminalNotificationOccursOnce() {
        assertStructuredCallbackFailure(0, "STREAM_DELIVERY_ERROR", 1);
        assertStructuredCallbackFailure(1, "STREAM_DELIVERY_ERROR", 1);
        assertStructuredCallbackFailure(2, "STREAM_DELIVERY_ERROR", 1);
        assertStructuredCallbackFailure(3, null, 0);

        TrackingResponse malformed = structuredSse("not-json");
        properties.getStructuredOutput().setMaxAttempts(1);
        OpenAiCompatibleChatService streamingService = createService(restTemplate,
                new RestTemplate(new SequencedTrackingExchange(malformed)), properties);
        AtomicInteger errors = new AtomicInteger();
        ChatStreamObserver<StructuredChatResponse<Result>> observer = new ChatStreamObserver<StructuredChatResponse<Result>>() {
            @Override public void onSubscribe(StreamCancellation cancellation) { }
            @Override public void onAttemptStart(int attempt) { }
            @Override public void onDelta(ChatStreamChunk chunk) { }
            @Override public void onComplete(StructuredChatResponse<Result> response) { }
            @Override public void onError(AiStreamError error) {
                errors.incrementAndGet();
                throw new IllegalStateException("downstream error callback failed");
            }
        };

        assertThatCode(() -> streamingService.chatStream("生成结果", Result.class, observer))
                .doesNotThrowAnyException();
        assertThat(errors).hasValue(1);
    }

    @Test
    void structuredValidationExceptionFromCompleteCallbackDoesNotRetryOrEmitAnotherTerminalEvent() {
        TrackingResponse response = structuredSse("{\"value\":\"ok\"}");
        SequencedTrackingExchange exchange = new SequencedTrackingExchange(response);
        OpenAiCompatibleChatService streamingService = createService(
                restTemplate, new RestTemplate(exchange), properties);
        AtomicInteger completeCalls = new AtomicInteger();
        StructuredRecordingObserver<Result> observer = new StructuredRecordingObserver<Result>() {
            @Override
            public void onComplete(StructuredChatResponse<Result> completed) {
                completeCalls.incrementAndGet();
                throw new StructuredOutputValidationException(StructuredOutputErrorType.INVALID_JSON);
            }
        };

        assertThatCode(() -> streamingService.chatStream("生成结果", Result.class, observer))
                .doesNotThrowAnyException();

        assertThat(observer.attempts).containsExactly(1);
        assertThat(exchange.requests).hasSize(1);
        assertThat(completeCalls).hasValue(1);
        assertThat(observer.errors).isEmpty();
    }

    private void assertStructuredCancellationAt(int stage, int expectedRequests) {
        TrackingResponse response = structuredSse("{\"value\":\"ok\"}");
        SequencedTrackingExchange exchange = new SequencedTrackingExchange(response);
        OpenAiCompatibleChatService streamingService = createService(
                restTemplate, new RestTemplate(exchange), properties);
        StructuredRecordingObserver<Result> observer = new StructuredRecordingObserver<Result>() {
            @Override
            public void onSubscribe(StreamCancellation cancellation) {
                super.onSubscribe(cancellation);
                if (stage == 0) cancellation.cancel();
            }

            @Override
            public void onAttemptStart(int attempt) {
                super.onAttemptStart(attempt);
                if (stage == 1) cancellation.cancel();
            }

            @Override
            public void onDelta(ChatStreamChunk chunk) {
                super.onDelta(chunk);
                if (stage == 2) cancellation.cancel();
            }
        };

        streamingService.chatStream("生成结果", Result.class, observer);

        assertThat(observer.completed).isNull();
        assertThat(observer.errors).extracting(AiStreamError::getCode).containsExactly("CANCELLED");
        assertThat(exchange.requests).hasSize(expectedRequests);
    }

    private void assertStructuredSingleError(StructuredRecordingObserver<?> observer,
                                             String code, String message) {
        assertThat(observer.completed).isNull();
        assertThat(observer.errors).hasSize(1);
        assertThat(observer.errors.get(0).getCode()).isEqualTo(code);
        assertThat(observer.errors.get(0).getMessage()).isEqualTo(message);
    }

    private void assertStructuredCallbackFailure(int stage, String expectedCode, int expectedErrorCalls) {
        TrackingResponse response = structuredSse("{\"value\":\"ok\"}");
        SequencedTrackingExchange exchange = new SequencedTrackingExchange(response);
        OpenAiCompatibleChatService streamingService = createService(
                restTemplate, new RestTemplate(exchange), properties);
        AtomicInteger completeCalls = new AtomicInteger();
        AtomicInteger errorCalls = new AtomicInteger();
        AtomicReference<AiStreamError> error = new AtomicReference<>();
        ChatStreamObserver<StructuredChatResponse<Result>> observer =
                new ChatStreamObserver<StructuredChatResponse<Result>>() {
            @Override
            public void onSubscribe(StreamCancellation cancellation) {
                if (stage == 0) throw new IllegalStateException("subscribe callback failed");
            }

            @Override
            public void onAttemptStart(int attempt) {
                if (stage == 1) throw new IllegalStateException("attempt callback failed");
            }

            @Override
            public void onDelta(ChatStreamChunk chunk) {
                if (stage == 2) throw new IllegalStateException("delta callback failed");
            }

            @Override
            public void onComplete(StructuredChatResponse<Result> completed) {
                completeCalls.incrementAndGet();
                if (stage == 3) throw new IllegalStateException("complete callback failed");
            }

            @Override
            public void onError(AiStreamError streamError) {
                errorCalls.incrementAndGet();
                error.set(streamError);
            }
        };

        assertThatCode(() -> streamingService.chatStream("生成结果", Result.class, observer))
                .doesNotThrowAnyException();

        assertThat(errorCalls).hasValue(expectedErrorCalls);
        if (expectedCode != null) assertThat(error.get().getCode()).isEqualTo(expectedCode);
        if (stage == 3) assertThat(completeCalls).hasValue(1);
    }

    private JsonNode requestJson(TrackingRequest request) throws IOException {
        return new ObjectMapper().readTree(request.body.toByteArray());
    }

    private String schemaText(String prompt) {
        String marker = "JSON Schema：\n";
        return prompt.substring(prompt.indexOf(marker) + marker.length());
    }

    private TrackingResponse structuredSse(String... deltas) {
        try {
            ObjectMapper mapper = new ObjectMapper();
            StringBuilder stream = new StringBuilder();
            for (String delta : deltas) {
                com.fasterxml.jackson.databind.node.ObjectNode root = mapper.createObjectNode();
                com.fasterxml.jackson.databind.node.ObjectNode deltaNode = mapper.createObjectNode();
                deltaNode.put("content", delta);
                com.fasterxml.jackson.databind.node.ObjectNode choice = mapper.createObjectNode();
                choice.set("delta", deltaNode);
                root.putArray("choices").add(choice);
                stream.append("data: ").append(mapper.writeValueAsString(root)).append("\n\n");
            }
            stream.append("data: [DONE]\n\n");
            return TrackingResponse.sse(stream.toString());
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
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

    private void assertStreamResourceFailure(IOException cause, String code, String message) {
        RestTemplate failingClient = new RestTemplate((uri, method) -> {
            throw cause;
        });
        OpenAiCompatibleChatService failingService = createService(restTemplate, failingClient, properties);
        RecordingObserver observer = new RecordingObserver();

        assertThatCode(() -> failingService.chatStream("hello", observer)).doesNotThrowAnyException();

        assertSingleError(observer, code, message);
    }

    private RecordingObserver stream(TrackingResponse response) {
        TrackingExchange exchange = new TrackingExchange(response);
        OpenAiCompatibleChatService streamingService = createService(
                restTemplate, new RestTemplate(exchange), properties);
        RecordingObserver observer = new RecordingObserver();
        assertThatCode(() -> streamingService.chatStream("hello", observer)).doesNotThrowAnyException();
        return observer;
    }

    private void assertSingleError(RecordingObserver observer, String code, String message) {
        assertThat(observer.completed).isNull();
        assertThat(observer.errors).hasSize(1);
        assertThat(observer.errors.get(0).getCode()).isEqualTo(code);
        assertThat(observer.errors.get(0).getMessage()).isEqualTo(message);
    }

    private OpenAiCompatibleChatService createService(RestTemplate client, AiProperties config) {
        return createService(client, client, config);
    }

    private OpenAiCompatibleChatService createService(RestTemplate client, RestTemplate streamingClient,
                                                       AiProperties config) {
        ObjectMapper mapper = new ObjectMapper();
        return new OpenAiCompatibleChatService(client, streamingClient, config, new JsonSchemaGenerator(mapper),
                new StructuredOutputValidator(mapper, Validation.buildDefaultValidatorFactory().getValidator()),
                new StructuredOutputPromptBuilder(mapper), mapper);
    }

    private static final class RecordingObserver implements ChatStreamObserver<ChatResponse> {
        private final CountDownLatch subscribed = new CountDownLatch(1);
        private final List<Integer> attempts = new ArrayList<>();
        private final List<ChatStreamChunk> deltas = new ArrayList<>();
        private final List<AiStreamError> errors = new ArrayList<>();
        private volatile StreamCancellation cancellation;
        private volatile ChatResponse completed;

        @Override
        public void onSubscribe(StreamCancellation cancellation) {
            this.cancellation = cancellation;
            subscribed.countDown();
        }

        @Override
        public void onAttemptStart(int attempt) {
            attempts.add(attempt);
        }

        @Override
        public void onDelta(ChatStreamChunk chunk) {
            deltas.add(chunk);
        }

        @Override
        public void onComplete(ChatResponse response) {
            completed = response;
        }

        @Override
        public void onError(AiStreamError error) {
            errors.add(error);
        }

        private List<String> deltaContents() {
            List<String> contents = new ArrayList<>();
            for (ChatStreamChunk delta : deltas) {
                contents.add(delta.getContent());
            }
            return contents;
        }
    }

    private static class StructuredRecordingObserver<T>
            implements ChatStreamObserver<StructuredChatResponse<T>> {
        protected final List<Integer> attempts = new ArrayList<>();
        protected final List<ChatStreamChunk> deltas = new ArrayList<>();
        protected final List<AiStreamError> errors = new ArrayList<>();
        protected volatile StreamCancellation cancellation;
        protected volatile StructuredChatResponse<T> completed;

        @Override
        public void onSubscribe(StreamCancellation cancellation) {
            this.cancellation = cancellation;
        }

        @Override
        public void onAttemptStart(int attempt) {
            attempts.add(attempt);
        }

        @Override
        public void onDelta(ChatStreamChunk chunk) {
            deltas.add(chunk);
        }

        @Override
        public void onComplete(StructuredChatResponse<T> response) {
            completed = response;
        }

        @Override
        public void onError(AiStreamError error) {
            errors.add(error);
        }

        private List<String> deltaContents() {
            List<String> contents = new ArrayList<>();
            for (ChatStreamChunk delta : deltas) contents.add(delta.getContent());
            return contents;
        }
    }

    private ChatStreamObserver<ChatResponse> cancellingObserver(
            AtomicReference<StreamCancellation> handle, List<AiStreamError> errors,
            boolean cancelOnAttemptStart) {
        return new ChatStreamObserver<ChatResponse>() {
            @Override
            public void onSubscribe(StreamCancellation cancellation) {
                handle.set(cancellation);
            }

            @Override
            public void onAttemptStart(int attempt) {
                if (cancelOnAttemptStart) {
                    handle.get().cancel();
                }
            }

            @Override
            public void onDelta(ChatStreamChunk chunk) { }

            @Override
            public void onComplete(ChatResponse response) { }

            @Override
            public void onError(AiStreamError error) {
                errors.add(error);
            }
        };
    }

    private static final class TrackingExchange implements ClientHttpRequestFactory {
        private final TrackingResponse response;
        private TrackingRequest request;

        private TrackingExchange(TrackingResponse response) {
            this.response = response;
        }

        @Override
        public ClientHttpRequest createRequest(URI uri, HttpMethod httpMethod) {
            request = new TrackingRequest(uri, httpMethod, response);
            return request;
        }
    }

    private static final class SequencedTrackingExchange implements ClientHttpRequestFactory {
        private final List<TrackingResponse> responses;
        private final List<TrackingRequest> requests = new ArrayList<>();

        private SequencedTrackingExchange(TrackingResponse... responses) {
            this.responses = Arrays.asList(responses);
        }

        @Override
        public ClientHttpRequest createRequest(URI uri, HttpMethod httpMethod) {
            if (requests.size() >= responses.size()) {
                throw new AssertionError("unexpected extra structured stream request");
            }
            TrackingRequest request = new TrackingRequest(
                    uri, httpMethod, responses.get(requests.size()));
            requests.add(request);
            return request;
        }
    }

    private static class TrackingRequest implements ClientHttpRequest {
        private final URI uri;
        private final HttpMethod method;
        private final TrackingResponse response;
        private final HttpHeaders headers = new HttpHeaders();
        private final ByteArrayOutputStream body = new ByteArrayOutputStream();
        private volatile boolean executed;

        private TrackingRequest(URI uri, HttpMethod method, TrackingResponse response) {
            this.uri = uri;
            this.method = method;
            this.response = response;
        }

        @Override
        public HttpMethod getMethod() {
            return method;
        }

        @Override
        public String getMethodValue() {
            return method.name();
        }

        @Override
        public URI getURI() {
            return uri;
        }

        @Override
        public HttpHeaders getHeaders() {
            return headers;
        }

        @Override
        public OutputStream getBody() {
            return body;
        }

        @Override
        public ClientHttpResponse execute() {
            executed = true;
            return response;
        }
    }

    private static final class CancelBeforeCallbackExchange implements ClientHttpRequestFactory {
        private final TrackingResponse response;
        private final AtomicReference<StreamCancellation> handle;
        private TrackingRequest request;

        private CancelBeforeCallbackExchange(TrackingResponse response,
                                             AtomicReference<StreamCancellation> handle) {
            this.response = response;
            this.handle = handle;
        }

        @Override
        public ClientHttpRequest createRequest(URI uri, HttpMethod httpMethod) {
            request = new TrackingRequest(uri, httpMethod, response);
            handle.get().cancel();
            return request;
        }
    }

    private static final class TrackingResponse implements ClientHttpResponse {
        private final HttpStatus status;
        private final HttpHeaders headers = new HttpHeaders();
        private final InputStream input;
        private final TrackingInputStream body;
        private volatile boolean closed;

        private TrackingResponse(HttpStatus status, InputStream input, TrackingInputStream body,
                                 MediaType contentType) {
            this.status = status;
            this.input = input;
            this.body = body;
            headers.setContentType(contentType);
        }

        private static TrackingResponse sse(String content) {
            TrackingInputStream input = new TrackingInputStream(content.getBytes(StandardCharsets.UTF_8));
            return new TrackingResponse(HttpStatus.OK, input, input, MediaType.TEXT_EVENT_STREAM);
        }

        private static TrackingResponse sse(BlockingInputStream input) {
            return new TrackingResponse(HttpStatus.OK, input, null, MediaType.TEXT_EVENT_STREAM);
        }

        private static TrackingResponse sse(ReadFailureInputStream input) {
            return new TrackingResponse(HttpStatus.OK, input, null, MediaType.TEXT_EVENT_STREAM);
        }

        private static TrackingResponse json(CountingInputStream input) {
            return new TrackingResponse(HttpStatus.OK, input, null, MediaType.APPLICATION_JSON);
        }

        private static TrackingResponse json(BlockingInputStream input) {
            return new TrackingResponse(HttpStatus.OK, input, null, MediaType.APPLICATION_JSON);
        }

        private static TrackingResponse emptyJson() {
            return new TrackingResponse(HttpStatus.OK, null, null, MediaType.APPLICATION_JSON);
        }

        private static TrackingResponse malformedContentType(String content, String contentType) {
            TrackingInputStream input = new TrackingInputStream(content.getBytes(StandardCharsets.UTF_8));
            TrackingResponse response = new TrackingResponse(
                    HttpStatus.OK, input, input, MediaType.APPLICATION_JSON);
            response.headers.set(HttpHeaders.CONTENT_TYPE, contentType);
            return response;
        }

        private static TrackingResponse http(HttpStatus status, String content) {
            TrackingInputStream input = new TrackingInputStream(content.getBytes(StandardCharsets.UTF_8));
            return new TrackingResponse(status, input, input, MediaType.APPLICATION_JSON);
        }

        @Override
        public HttpStatus getStatusCode() {
            return status;
        }

        @Override
        public int getRawStatusCode() {
            return status.value();
        }

        @Override
        public String getStatusText() {
            return status.getReasonPhrase();
        }

        @Override
        public void close() {
            closed = true;
            if (input == null) {
                return;
            }
            try {
                input.close();
            } catch (IOException ignored) {
                // 测试替身只记录关闭动作。
            }
        }

        @Override
        public InputStream getBody() {
            return input;
        }

        @Override
        public HttpHeaders getHeaders() {
            return headers;
        }
    }

    private static final class TrackingInputStream extends ByteArrayInputStream {
        private volatile boolean closed;

        private TrackingInputStream(byte[] bytes) {
            super(bytes);
        }

        @Override
        public void close() throws IOException {
            closed = true;
            super.close();
        }
    }

    private static final class BlockingInputStream extends InputStream {
        private final CountDownLatch readStarted = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);
        private final AtomicBoolean closed = new AtomicBoolean(false);

        @Override
        public int read() throws IOException {
            readStarted.countDown();
            try {
                released.await();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", exception);
            }
            if (closed.get()) {
                throw new IOException("closed");
            }
            return -1;
        }

        @Override
        public void close() {
            closed.set(true);
            released.countDown();
        }
    }

    private static final class ReadFailureInputStream extends InputStream {
        private final IOException failure;
        private final AtomicBoolean closed = new AtomicBoolean(false);

        private ReadFailureInputStream(IOException failure) {
            this.failure = failure;
        }

        @Override
        public int read() throws IOException {
            throw failure;
        }

        @Override
        public void close() {
            closed.set(true);
        }
    }

    private static final class CountingInputStream extends ByteArrayInputStream {
        private final AtomicInteger bytesRead = new AtomicInteger();
        private final AtomicBoolean closed = new AtomicBoolean(false);

        private CountingInputStream(byte[] bytes) {
            super(bytes);
        }

        @Override
        public synchronized int read(byte[] bytes, int offset, int length) {
            int read = super.read(bytes, offset, length);
            if (read > 0) {
                bytesRead.addAndGet(read);
            }
            return read;
        }

        @Override
        public void close() throws IOException {
            closed.set(true);
            super.close();
        }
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

    public static class PatternResult {
        @Pattern(regexp = "ok")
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
