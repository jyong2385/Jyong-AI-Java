package com.jyong.ai.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.jyong.ai.structured.model.StructuredResponseFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AiPropertiesTests {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfiguration.class);

    @Test
    void bindsSafeDefaults() {
        contextRunner.run(context -> {
            AiProperties properties = context.getBean(AiProperties.class);
            assertThat(properties.getProvider()).isEqualTo("mock");
            assertThat(properties.getOpenaiCompatible().getBaseUrl()).isEqualTo("https://api.openai.com");
            assertThat(properties.getOpenaiCompatible().getApiKey()).isEmpty();
            assertThat(properties.getOpenaiCompatible().getModel()).isEqualTo("gpt-3.5-turbo");
            assertThat(properties.getOpenaiCompatible().getConnectTimeoutMs()).isEqualTo(5000);
            assertThat(properties.getOpenaiCompatible().getReadTimeoutMs()).isEqualTo(30000);
            assertThat(properties.getOpenaiCompatible().getStreamReadTimeoutMs()).isEqualTo(300000);
            assertThat(properties.getStreaming().getSseTimeoutMs()).isZero();
            assertThat(properties.getStreaming().getCorePoolSize()).isEqualTo(2);
            assertThat(properties.getStreaming().getMaxPoolSize()).isEqualTo(8);
            assertThat(properties.getStreaming().getQueueCapacity()).isEqualTo(32);
            assertThat(properties.getStructuredOutput().getMaxAttempts()).isEqualTo(3);
            assertThat(properties.getStructuredOutput().getResponseFormat())
                    .isEqualTo(StructuredResponseFormat.JSON_OBJECT);
        });
    }

    @Test
    void bindsExplicitOverrides() {
        contextRunner.withPropertyValues(
                "ai.provider=openai-compatible",
                "ai.openai-compatible.base-url=https://example.test",
                "ai.openai-compatible.api-key=test-key",
                "ai.openai-compatible.model=test-model",
                "ai.openai-compatible.connect-timeout-ms=100",
                "ai.openai-compatible.read-timeout-ms=200",
                "ai.openai-compatible.stream-read-timeout-ms=600000",
                "ai.streaming.sse-timeout-ms=12345",
                "ai.streaming.core-pool-size=3",
                "ai.streaming.max-pool-size=7",
                "ai.streaming.queue-capacity=11",
                "ai.structured-output.max-attempts=5",
                "ai.structured-output.response-format=json-schema")
                .run(context -> {
                    AiProperties properties = context.getBean(AiProperties.class);
                    assertThat(properties.getProvider()).isEqualTo("openai-compatible");
                    assertThat(properties.getOpenaiCompatible().getBaseUrl()).isEqualTo("https://example.test");
                    assertThat(properties.getOpenaiCompatible().getApiKey()).isEqualTo("test-key");
                    assertThat(properties.getOpenaiCompatible().getModel()).isEqualTo("test-model");
                    assertThat(properties.getOpenaiCompatible().getConnectTimeoutMs()).isEqualTo(100);
                    assertThat(properties.getOpenaiCompatible().getReadTimeoutMs()).isEqualTo(200);
                    assertThat(properties.getOpenaiCompatible().getStreamReadTimeoutMs()).isEqualTo(600000);
                    assertThat(properties.getStreaming().getSseTimeoutMs()).isEqualTo(12345);
                    assertThat(properties.getStreaming().getCorePoolSize()).isEqualTo(3);
                    assertThat(properties.getStreaming().getMaxPoolSize()).isEqualTo(7);
                    assertThat(properties.getStreaming().getQueueCapacity()).isEqualTo(11);
                    assertThat(properties.getStructuredOutput().getMaxAttempts()).isEqualTo(5);
                    assertThat(properties.getStructuredOutput().getResponseFormat())
                            .isEqualTo(StructuredResponseFormat.JSON_SCHEMA);
                });
    }

    @Test
    void rejectsStructuredOutputAttemptsOutsideSafeRange() {
        contextRunner.withPropertyValues("ai.structured-output.max-attempts=6")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void rejectsUnsafeStreamingExecutorAndTimeoutValues() {
        contextRunner.withPropertyValues("ai.streaming.sse-timeout-ms=-1")
                .run(context -> assertThat(context).hasFailed());
        contextRunner.withPropertyValues("ai.streaming.core-pool-size=0")
                .run(context -> assertThat(context).hasFailed());
        contextRunner.withPropertyValues(
                        "ai.streaming.core-pool-size=4",
                        "ai.streaming.max-pool-size=3")
                .run(context -> assertThat(context).hasFailed());
        contextRunner.withPropertyValues("ai.streaming.queue-capacity=-1")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void createsBoundedStreamingExecutorFromConfiguration() {
        AiProperties properties = new AiProperties();
        properties.getStreaming().setCorePoolSize(2);
        properties.getStreaming().setMaxPoolSize(5);
        properties.getStreaming().setQueueCapacity(7);

        ThreadPoolTaskExecutor executor = new AiStreamingConfig()
                .aiStreamingTaskExecutor(properties);
        executor.initialize();
        try {
            assertThat(executor.getCorePoolSize()).isEqualTo(2);
            assertThat(executor.getMaxPoolSize()).isEqualTo(5);
            assertThat(executor.getThreadPoolExecutor().getQueue().remainingCapacity()).isEqualTo(7);
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void shutdownCancelsQueuedStreamingTaskAndRejectsNewSubmission() throws Exception {
        AiProperties properties = new AiProperties();
        properties.getStreaming().setCorePoolSize(1);
        properties.getStreaming().setMaxPoolSize(1);
        properties.getStreaming().setQueueCapacity(1);
        ThreadPoolTaskExecutor executor = new AiStreamingConfig()
                .aiStreamingTaskExecutor(properties);
        executor.initialize();
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            executor.submit(() -> {
                running.countDown();
                try {
                    release.await();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            });
            assertThat(running.await(1, TimeUnit.SECONDS)).isTrue();
            Future<?> queued = executor.submit(() -> { });

            executor.shutdown();

            assertThat(queued.isCancelled()).isTrue();
            assertThatThrownBy(() -> executor.submit(() -> { }))
                    .isInstanceOf(TaskRejectedException.class);
        } finally {
            release.countDown();
            executor.shutdown();
        }
    }

    @Test
    void configuresNormalAndStreamingClientsWithSharedConnectButDistinctReadTimeouts() {
        AiProperties properties = new AiProperties();
        properties.getOpenaiCompatible().setConnectTimeoutMs(111);
        properties.getOpenaiCompatible().setReadTimeoutMs(222);
        properties.getOpenaiCompatible().setStreamReadTimeoutMs(333);
        RestTemplate normal = new RestTemplate();
        RestTemplate streaming = new RestTemplate();
        RestTemplateBuilder normalBuilder = builderReturning(normal);
        RestTemplateBuilder streamingBuilder = builderReturning(streaming);
        RestTemplateConfig config = new RestTemplateConfig();

        assertThat(config.aiRestTemplate(normalBuilder, properties)).isSameAs(normal);
        assertThat(config.aiStreamingRestTemplate(streamingBuilder, properties)).isSameAs(streaming);

        verify(normalBuilder).setConnectTimeout(Duration.ofMillis(111));
        verify(streamingBuilder).setConnectTimeout(Duration.ofMillis(111));
        verify(normalBuilder).setReadTimeout(Duration.ofMillis(222));
        verify(streamingBuilder).setReadTimeout(Duration.ofMillis(333));
    }

    private RestTemplateBuilder builderReturning(RestTemplate client) {
        RestTemplateBuilder builder = mock(RestTemplateBuilder.class);
        given(builder.setConnectTimeout(org.mockito.ArgumentMatchers.any(Duration.class))).willReturn(builder);
        given(builder.setReadTimeout(org.mockito.ArgumentMatchers.any(Duration.class))).willReturn(builder);
        given(builder.build()).willReturn(client);
        return builder;
    }

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AiProperties.class)
    static class TestConfiguration {
    }
}
