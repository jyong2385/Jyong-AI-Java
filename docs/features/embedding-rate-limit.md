# 知识库切片向量化本地限流

## 适用场景

定时任务可以并行处理多个文档，但所有文档的切片批次必须共享一个模型调用上限。本功能适合单机 JVM：默认每批 10 个切片、每秒最多启动 2 个请求、最多 2 个请求同时在途。

## 接入方式

实现 `EmbeddingClient<T>`，让 `embed(List<String>)` 调用真实向量化模型，再使用 `RateLimitedEmbeddingClient<T>`：

```java
RateLimitedEmbeddingClient<VectorResult> client = new RateLimitedEmbeddingClient<>(
        modelClient, embeddingRateLimiter, properties.getBatchSize(), 3,
        Duration.ofMillis(200), Duration.ofSeconds(5), 0.2D);
List<VectorResult> results = client.embedInBatches(chunks);
```

应用上下文会提供共享的 `EmbeddingRateLimiter` Bean。不要在每个文档任务中重新创建限流器，否则 6 个文档会各自拥有独立配额，无法保护模型总资源。

## 配置

```yaml
ai:
  embedding:
    rate-limit:
      batch-size: 10
      requests-per-second: 2
      max-concurrent-requests: 2
      acquire-timeout: 30s
      max-attempts: 3
      initial-backoff: 200ms
      max-backoff: 5s
      jitter-ratio: 0.2
```

文档同时处理数量由上层定时任务的有界执行器控制，例如配置为 6；本限流组件不负责创建文档线程。

## 重试边界

只有模型客户端明确抛出 `EmbeddingTransientException` 才会重试，适用于 429、超时和临时 5xx。参数错误、鉴权失败和数据错误直接失败。限流等待超时抛出 `EmbeddingRateLimitException`，由任务层决定稍后重试、暂停或将文档置为待处理。

## 单机限制

限流状态只在当前 JVM 内存中有效。部署多个实例时，每个实例都有独立速率和并发额度；如果模型配额是集群共享的，需要后续把 `EmbeddingRateLimiter` 替换为 Redis 等分布式实现。
