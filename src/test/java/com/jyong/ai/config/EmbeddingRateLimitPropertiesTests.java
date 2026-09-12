package com.jyong.ai.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Import;
import com.jyong.ai.embedding.EmbeddingRateLimiter;

import static org.assertj.core.api.Assertions.assertThat;

class EmbeddingRateLimitPropertiesTests {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfiguration.class);

    @Test
    void bindsSafeDefaults() {
        contextRunner.run(context -> {
            EmbeddingRateLimitProperties properties = context.getBean(EmbeddingRateLimitProperties.class);
            assertThat(properties.getBatchSize()).isEqualTo(10);
            assertThat(properties.getMaxTokensPerBatch()).isEqualTo(7000L);
            assertThat(properties.getRequestsPerSecond()).isEqualTo(2D);
            assertThat(properties.getTokensPerMinute()).isEqualTo(100000L);
            assertThat(properties.getMaxConcurrentRequests()).isEqualTo(2);
            assertThat(properties.getAcquireTimeout()).isEqualTo(java.time.Duration.ofSeconds(30));
            assertThat(properties.getMaxAttempts()).isEqualTo(3);
            assertThat(properties.getInitialBackoff()).isEqualTo(java.time.Duration.ofSeconds(3));
            assertThat(properties.getMaxBackoff()).isEqualTo(java.time.Duration.ofSeconds(30));
            assertThat(properties.getJitterRatio()).isEqualTo(0.2D);
            assertThat(context.getBean(EmbeddingRateLimiter.class)).isNotNull();
        });
    }

    @Test
    void bindsOverridesAndRejectsInvalidValues() {
        contextRunner.withPropertyValues(
                "ai.embedding.rate-limit.batch-size=20",
                "ai.embedding.rate-limit.max-tokens-per-batch=5000",
                "ai.embedding.rate-limit.requests-per-second=4",
                "ai.embedding.rate-limit.tokens-per-minute=80000",
                "ai.embedding.rate-limit.max-concurrent-requests=3",
                "ai.embedding.rate-limit.acquire-timeout=10s",
                "ai.embedding.rate-limit.max-attempts=5",
                "ai.embedding.rate-limit.initial-backoff=100ms",
                "ai.embedding.rate-limit.max-backoff=2s",
                "ai.embedding.rate-limit.jitter-ratio=0.1")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(EmbeddingRateLimitProperties.class).getBatchSize())
                            .isEqualTo(20);
                });

        contextRunner.withPropertyValues("ai.embedding.rate-limit.batch-size=0")
                .run(context -> assertThat(context).hasFailed());
        contextRunner.withPropertyValues("ai.embedding.rate-limit.jitter-ratio=1.1")
                .run(context -> assertThat(context).hasFailed());
    }

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(EmbeddingRateLimitProperties.class)
    @Import(EmbeddingRateLimitConfig.class)
    static class TestConfiguration {
    }
}
