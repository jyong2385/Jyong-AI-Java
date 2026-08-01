# 流式 AI 聊天

## 功能概览

流式聊天在保留既有同步 `AiChatService.chat(...)` 与 `POST /api/ai/chat` 行为的同时，让调用方逐段接收模型输出。实现采用阻塞式上游读取、观察者回调和 Spring MVC `SseEmitter`，不引入 WebFlux。OpenAI-compatible 模式向 `/v1/chat/completions` 发送与同步调用相同的消息、模型和结构化约束，并额外设置 `stream: true`。

文本流会实时发送有效 delta，并在收到上游 `[DONE]` 后用全部 delta 的拼接结果完成。结构化流也发送原始 JSON 文本片段，但只有聚合、Schema、严格 Jackson 和 Bean Validation 全部通过后的类型对象才能进入完成回调。

## Java API 与观察者契约

`AiChatService` 保留同步方法，并新增两个流式重载：

```java
void chatStream(
        String message,
        ChatStreamObserver<ChatResponse> observer);

<T> void chatStream(
        String message,
        Class<T> responseType,
        ChatStreamObserver<StructuredChatResponse<T>> observer);
```

一次流式调用通过 `ChatStreamObserver<T>` 交付生命周期事件：

1. `onSubscribe(StreamCancellation cancellation)` 在上游读取前提供取消句柄。调用方必须保存它，并在不再消费流时调用 `cancel()`。
2. `onAttemptStart(int attempt)` 标记一次请求开始。文本流通常只有 `attempt=1`；结构化输出重试会递增该值。
3. `onDelta(ChatStreamChunk chunk)` 交付非空文本片段；片段包含 `content`、`provider`、`model` 和所属 `attempt`。
4. `onComplete(T response)` 交付唯一成功终态。文本返回与同步方法相同的 `ChatResponse`；结构化流返回 `StructuredChatResponse<T>`。
5. `onError(AiStreamError error)` 交付唯一失败终态，只包含稳定 `code` 和安全 `message`。

观察者回调可能由服务执行线程触发，调用方应保证实现适合其并发模型。取消、完成或错误以后不得继续消费片段。未实现流式能力的其他供应商会先提供取消句柄，再返回 `STREAMING_NOT_SUPPORTED`。

## 文本流与结构化流语义

OpenAI-compatible 文本流从 `choices[0].delta.content` 读取增量，忽略只有角色信息、`content: null` 或空字符串的事件。收到 `[DONE]` 且至少有一个有效片段后，完整响应的 `content` 等于全部 delta 按顺序拼接的结果；提前 EOF、畸形 JSON、缺失必要结构或无有效内容映射为 `UPSTREAM_INVALID_RESPONSE`。

结构化流按尝试分别累积 JSON 文本：

- `onDelta` 中的内容可能是不完整 JSON token，也尚未通过 Schema、反序列化或 Bean Validation；它只适合展示或诊断当前生成进度，不能作为业务数据。
- 新的 `onAttemptStart(n)` 是重置信号：调用方必须丢弃之前尝试展示或缓存的全部 delta，不能把不同 `attempt` 的片段拼接在一起。
- 只有收到 `[DONE]` 后才校验当前尝试的完整字符串。校验成功时，`onComplete` 中的 `data` 才是可交付的业务对象，`attempts` 表示实际尝试次数。
- 只有完整结构化内容校验失败才按 `ai.structured-output.max-attempts` 重试；鉴权、HTTP、网络、超时和传输错误立即结束。耗尽尝试后返回 `AI_INVALID_STRUCTURED_OUTPUT`，错误中不包含模型原文。

可复现的上游 SSE、期望 delta、最终文本和两次结构化尝试结果保存在 [`src/test/resources/test-data/streaming-chat/`](../../src/test/resources/test-data/streaming-chat/)；[`expected-events.json`](../../src/test/resources/test-data/streaming-chat/expected-events.json) 只描述期望事件，不复制解析或校验实现。

## REST SSE 协议

通用 REST 入口只暴露文本流，因为 HTTP 请求不能安全传入任意 Java `Class<T>`：

```text
POST /api/ai/chat/stream
Content-Type: application/json
Accept: text/event-stream

{"message":"请介绍流式输出"}
```

请求体和 400 参数校验与 `POST /api/ai/chat` 相同。控制器立即返回 SSE 通道，再由有界执行器执行阻塞式服务调用。正常事件顺序如下：

```text
event:attempt-start
data:{"attempt":1}

event:delta
data:{"content":"...","provider":"...","model":"...","attempt":1}

event:complete
data:{"content":"...","provider":"...","model":"..."}
```

失败时以 `event:error` 发送 `{"code":"...","message":"..."}` 并结束 SSE。响应流一旦建立，错误事件仍属于 HTTP 200，不能再改写 HTTP 状态码。执行器饱和使用 `STREAM_CAPACITY_EXCEEDED`；意外 Web 服务异常使用安全的 `STREAM_FAILED`；上游错误沿用 `UPSTREAM_AUTH_ERROR`、`UPSTREAM_TIMEOUT`、`UPSTREAM_ERROR` 和 `UPSTREAM_INVALID_RESPONSE` 等稳定分类。错误事件不包含上游原文、密钥、异常类型或堆栈。

## 取消、超时与资源边界

`StreamCancellation.cancel()` 是并发关闭当前阻塞响应 body 的即时机制。它是幂等的：已注册输入流会被关闭，先取消后注册的资源也会立即关闭。REST 适配器在客户端 completion、timeout、error、SSE 发送失败以及服务成功或失败终态上统一取消；仍在队列中的任务也会被取消并从执行器队列移除。

取消能力存在明确的网络阶段边界：

- 请求发起前和写请求体前会检查取消状态。
- 获得响应 body 后，输入流会注册到取消句柄；此时 `cancel()` 可以通过关闭资源解除阻塞读取。
- DNS 解析、TCP 连接建立和等待响应头阶段还没有可注册的响应资源，因此取消句柄不能保证即时中止。
- `ai.openai-compatible.connect-timeout-ms` 约束底层连接建立，但不严格约束 DNS；DNS 由 JVM 和操作系统 resolver 控制。
- `ai.openai-compatible.stream-read-timeout-ms` 约束等待响应头及流式读取的网络空闲时间；超时映射为 `UPSTREAM_TIMEOUT`。同步调用仍使用独立的 `read-timeout-ms`。
- `ai.streaming.sse-timeout-ms` 是下游 `SseEmitter` 生命周期超时；默认 `0` 表示不由服务端计时结束，生命周期由客户端取消或上游终态控制。

线程中断只在读取前或 SSE 事件边界辅助检查，不能单独解除正在阻塞的网络读取；运行中的任务依靠取消句柄关闭响应资源。

## 配置

| 配置 | 环境变量 | 默认值 | 作用 |
|---|---|---:|---|
| `ai.openai-compatible.stream-read-timeout-ms` | `AI_STREAM_READ_TIMEOUT_MS` | `300000` | 等待响应头及流式读取的网络空闲超时。 |
| `ai.streaming.sse-timeout-ms` | `AI_STREAM_SSE_TIMEOUT_MS` | `0` | 下游 SSE 生命周期超时；`0` 表示不设置服务端超时。 |
| `ai.streaming.core-pool-size` | `AI_STREAM_CORE_POOL_SIZE` | `2` | 流式执行器核心线程数。 |
| `ai.streaming.max-pool-size` | `AI_STREAM_MAX_POOL_SIZE` | `8` | 流式执行器最大线程数，不能小于核心线程数。 |
| `ai.streaming.queue-capacity` | `AI_STREAM_QUEUE_CAPACITY` | `32` | 等待执行的流式任务容量，可以为 `0`。 |

结构化重试次数和 `response_format` 继续使用 [结构化输出](structured-output.md) 中的配置。安全的默认值位于 [`application.yml`](../../src/main/resources/application.yml)。

## Mock 与扩展边界

默认 Mock 不访问网络，行为刻意保持简单且可预测：

- 文本流按 `onSubscribe -> onAttemptStart(1) -> onDelta -> onComplete` 同步回调；唯一 delta 就是完整的 `Mock AI 收到消息：...` 响应。
- 结构化流按 `onSubscribe -> onAttemptStart(1) -> onComplete` 同步回调，反射创建空 JavaBean；它不发送 JSON delta，不生成 Schema，不解析 JSON，不执行 Bean Validation，也不重试。
- Mock 只用于本地连通性与调用协议演示，不能证明真实流式网络、结构化约束或业务数据有效性。

若要通过 REST 暴露某个结构化类型，应由具体业务定义固定 DTO 和专用 SSE 端点，不要让客户端传入任意类型名。新增供应商时实现 `AiChatService` 的流式重载，并遵守取消句柄、单终态、安全错误和结构化完成语义。

## 相关资源

- [流式模型调用设计](../designs/2026-08-01-streaming-ai-chat-design.md)
- [结构化输出功能说明](structured-output.md)
- [项目结构导航](../PROJECT_STRUCTURE.md)
- [测试报告](../testing/2026-08-01-streaming-ai-chat-test-report.md)
