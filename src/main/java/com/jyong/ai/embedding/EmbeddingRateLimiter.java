package com.jyong.ai.embedding;

import java.util.concurrent.Callable;

/** 统一限制向量化请求的启动速率和在途并发数。 */
public interface EmbeddingRateLimiter {
    <T> T execute(Callable<T> action) throws Exception;
}
