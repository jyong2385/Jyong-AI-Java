package com.jyong.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import javax.validation.constraints.DecimalMax;
import javax.validation.constraints.DecimalMin;
import javax.validation.constraints.AssertTrue;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import java.time.Duration;

/** 向量化接口本地限流参数；同一 JVM 内的所有文档任务共享这些限制。 */
@ConfigurationProperties(prefix = "ai.embedding.rate-limit")
@Validated
public class EmbeddingRateLimitProperties {
    @Min(1)
    @Max(10000)
    private int batchSize = 10;
    /** 单批 token 上限；具体模型接入方应按模型上下文窗口调整。 */
    @Min(0)
    private long maxTokensPerBatch = 7000L;
    @DecimalMin(value = "0.001")
    @DecimalMax(value = "10000")
    private double requestsPerSecond = 2D;
    /** 每分钟 token 配额，0 表示不启用 TPM 限制。 */
    @Min(0)
    private long tokensPerMinute = 100000L;
    @Min(1)
    @Max(1000)
    private int maxConcurrentRequests = 2;
    private Duration acquireTimeout = Duration.ofSeconds(30);
    @Min(1)
    @Max(10)
    private int maxAttempts = 3;
    /** 模型被限流或返回 503 后，默认先等待 3 秒再发起下一次请求。 */
    private Duration initialBackoff = Duration.ofSeconds(3);
    private Duration maxBackoff = Duration.ofSeconds(30);
    @DecimalMin("0.0")
    @DecimalMax("1.0")
    private double jitterRatio = 0.2D;

    public int getBatchSize() { return batchSize; }
    public void setBatchSize(int batchSize) { this.batchSize = batchSize; }
    public long getMaxTokensPerBatch() { return maxTokensPerBatch; }
    public void setMaxTokensPerBatch(long maxTokensPerBatch) { this.maxTokensPerBatch = maxTokensPerBatch; }
    public double getRequestsPerSecond() { return requestsPerSecond; }
    public void setRequestsPerSecond(double requestsPerSecond) { this.requestsPerSecond = requestsPerSecond; }
    public long getTokensPerMinute() { return tokensPerMinute; }
    public void setTokensPerMinute(long tokensPerMinute) { this.tokensPerMinute = tokensPerMinute; }
    public int getMaxConcurrentRequests() { return maxConcurrentRequests; }
    public void setMaxConcurrentRequests(int maxConcurrentRequests) { this.maxConcurrentRequests = maxConcurrentRequests; }
    public Duration getAcquireTimeout() { return acquireTimeout; }
    public void setAcquireTimeout(Duration acquireTimeout) { this.acquireTimeout = acquireTimeout; }
    public int getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
    public Duration getInitialBackoff() { return initialBackoff; }
    public void setInitialBackoff(Duration initialBackoff) { this.initialBackoff = initialBackoff; }
    public Duration getMaxBackoff() { return maxBackoff; }
    public void setMaxBackoff(Duration maxBackoff) { this.maxBackoff = maxBackoff; }
    public double getJitterRatio() { return jitterRatio; }
    public void setJitterRatio(double jitterRatio) { this.jitterRatio = jitterRatio; }

    @AssertTrue(message = "限流等待和退避时间必须有效，最大退避不能小于初始退避")
    public boolean isDurationRangeValid() {
        return acquireTimeout != null && !acquireTimeout.isNegative() && !acquireTimeout.isZero()
                && initialBackoff != null && !initialBackoff.isNegative()
                && maxBackoff != null && !maxBackoff.isNegative()
                && maxBackoff.compareTo(initialBackoff) >= 0;
    }
}
