package com.jyong.ai.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.jyong.ai.structured.model.StructuredResponseFormat;

import static org.assertj.core.api.Assertions.assertThat;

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

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AiProperties.class)
    static class TestConfiguration {
    }
}
