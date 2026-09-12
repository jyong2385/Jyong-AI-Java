package com.jyong.ai.config;

import com.jyong.ai.embedding.EmbeddingRateLimiter;
import com.jyong.ai.embedding.InMemoryEmbeddingRateLimiter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 创建单机共享限流器；向量化客户端通过注入该接口接入，避免各文档任务各自限流。 */
@Configuration
public class EmbeddingRateLimitConfig {
    @Bean
    @ConditionalOnMissingBean(EmbeddingRateLimiter.class)
    public EmbeddingRateLimiter embeddingRateLimiter(EmbeddingRateLimitProperties properties) {
        return new InMemoryEmbeddingRateLimiter(properties.getRequestsPerSecond(),
                properties.getMaxConcurrentRequests(), properties.getTokensPerMinute(),
                properties.getAcquireTimeout());
    }
}
