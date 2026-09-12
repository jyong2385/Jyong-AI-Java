# 知识库切片向量化本地限流

## 适用场景

定时任务可以并行处理多个文档，但所有文档的切片批次必须共享一个模型调用上限。本功能适合单机 JVM：默认每批最多 10 个切片、最多 7000 token、每秒最多启动 2 个请求、每分钟最多 100000 token、最多 2 个请求同时在途。

## 接入方式

实现 `EmbeddingClient<T>`，让 `embed(List<String>)` 调用真实向量化模型，再使用 `RateLimitedEmbeddingClient<T>`：

```java
RateLimitedEmbeddingClient<VectorResult> client = new RateLimitedEmbeddingClient<>(
        modelClient, embeddingRateLimiter, properties.getBatchSize(), 3,
        Duration.ofSeconds(3), Duration.ofSeconds(30), 0.2D);
List<VectorResult> results = client.embedInBatches(chunks);
```

启用 token 感知组批时，需要把模型匹配的估算器和 token 上限传入；客户端会在切片数量或 token 即将超限时提交当前批次：

```java
RateLimitedEmbeddingClient<VectorResult> client = new RateLimitedEmbeddingClient<>(
        modelClient, embeddingRateLimiter, 10, 7000,
        tokenizer::countTokens, 3, Duration.ofSeconds(3), Duration.ofSeconds(30), 0.2D);
List<VectorResult> results = client.embedInBatches(chunks);
```

应用上下文会提供共享的 `EmbeddingRateLimiter` Bean。不要在每个文档任务中重新创建限流器，否则 6 个文档会各自拥有独立配额，无法保护模型总资源。

## 配置

```yaml
ai:
  embedding:
    rate-limit:
      batch-size: 10
      max-tokens-per-batch: 7000
      requests-per-second: 2
      tokens-per-minute: 100000
      max-concurrent-requests: 2
      acquire-timeout: 30s
      max-attempts: 3
      initial-backoff: 3s
      max-backoff: 30s
      jitter-ratio: 0.2
```

文档同时处理数量由上层定时任务的有界执行器控制，例如配置为 6；本限流组件不负责创建文档线程。

## 重试边界

模型返回 429 或 503、限流器等待超时，以及模型客户端明确抛出的 `EmbeddingTransientException` 都会进入延迟重试。默认首次等待 3 秒，后续按指数退避，最多等待 30 秒；每次重试都会重新申请 QPS、并发和 TPM 配额。参数错误、鉴权失败和数据错误直接失败。达到最大尝试次数后才抛出最后一次异常。

## 单机限制

限流状态只在当前 JVM 内存中有效。部署多个实例时，每个实例都有独立速率和并发额度；如果模型配额是集群共享的，需要后续把 `EmbeddingRateLimiter` 替换为 Redis 等分布式实现。
