package com.jyong.ai.embedding;

import java.util.concurrent.Callable;

/** 统一限制向量化请求的启动速率和在途并发数。 */
public interface EmbeddingRateLimiter {
    <T> T execute(Callable<T> action) throws Exception;

    /**
     * 按本次请求的估算 token 数申请配额。旧实现未启用 TPM 时自动退化为普通调用，
     * 使已有的限流器和调用方保持兼容。
     */
    default <T> T execute(long estimatedTokens, Callable<T> action) throws Exception {
        return execute(action);
    }
}
