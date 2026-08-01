package com.jyong.ai.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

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
                "ai.openai-compatible.read-timeout-ms=200")
                .run(context -> {
                    AiProperties properties = context.getBean(AiProperties.class);
                    assertThat(properties.getProvider()).isEqualTo("openai-compatible");
                    assertThat(properties.getOpenaiCompatible().getBaseUrl()).isEqualTo("https://example.test");
                    assertThat(properties.getOpenaiCompatible().getApiKey()).isEqualTo("test-key");
                    assertThat(properties.getOpenaiCompatible().getModel()).isEqualTo("test-model");
                    assertThat(properties.getOpenaiCompatible().getConnectTimeoutMs()).isEqualTo(100);
                    assertThat(properties.getOpenaiCompatible().getReadTimeoutMs()).isEqualTo(200);
                });
    }

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AiProperties.class)
    static class TestConfiguration {
    }
}
