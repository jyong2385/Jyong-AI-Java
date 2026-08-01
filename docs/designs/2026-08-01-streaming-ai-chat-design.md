# 通用流式模型调用设计

## 1. 背景与目标

当前 `AiChatService` 只提供等待完整响应后一次性返回的非流式调用。模型输出较长时，客户端在较长时间内收不到任何数据，上游读取、网关或调用方可能先触发超时。

本次新增通用流式调用能力，目标如下：

- 调用方可以明确选择流式或非流式调用；
- 现有非流式 API 保持兼容；
- 两种模式复用相同消息和目标 Java 类型，最终结果使用相同响应 DTO；
- 文本输出实时传递增量内容；
- 结构化 JSON 可以流式接收原始片段，但只在完整组装并通过现有校验后交付最终类型对象；
- 支持结构化输出重试、调用取消、资源关闭和安全错误边界；
- 继续使用 Java 8、Spring MVC 和 `RestTemplate`，不为单一能力引入 WebFlux。

## 2. 方案选择

采用“阻塞流读取 + 观察者回调 + Spring MVC SSE”方案。

与引入 Reactor `Flux` 相比，该方案不改变项目技术栈和现有同步调用模型；与直接暴露上游 `InputStream` 相比，它把 SSE 协议解析、异常映射、资源释放、JSON 聚合及验证继续封装在通用基础设施中。

流式服务方法在当前执行线程持续读取上游响应。REST 控制器通过受控任务执行器运行该方法，并立即向客户端返回 `SseEmitter`，从而不长期占用 Servlet 请求线程。

## 3. 公共 Java API

保留现有接口：

```java
ChatResponse chat(String message);

<T> StructuredChatResponse<T> chat(String message, Class<T> responseType);
```

新增流式重载：

```java
void chatStream(
        String message,
        ChatStreamObserver<ChatResponse> observer);

<T> void chatStream(
        String message,
        Class<T> responseType,
        ChatStreamObserver<StructuredChatResponse<T>> observer);
```

`ChatStreamObserver<T>` 提供以下回调：

- `onAttemptStart(int attempt)`：开始一次请求；结构化重试时通知调用方清除上一轮未验证片段；
- `onSubscribe(StreamCancellation cancellation)`：服务在读取上游前交付的必实现回调；调用方保存句柄，并在取消路径调用 `cancel()`；
- `onDelta(ChatStreamChunk chunk)`：收到增量文本，包含 `content`、`provider`、`model` 和 `attempt`；
- `onComplete(T response)`：输出完成。`T` 与对应非流式方法的返回类型完全一致；
- `onError(AiStreamError error)`：返回稳定错误码和安全消息，不携带上游原文、密钥或堆栈；

`StreamCancellation` 是唯一保证可并发关闭阻塞上游读取的即时取消机制。控制器收到 completion、timeout 或 error 时必须调用
`cancel()`；其他调用方也必须在不再消费流时调用它。

接口默认实现返回“不支持流式输出”的稳定错误，便于其他供应商逐步实现。Mock 实现同步发送一段 delta 和一个完整结果，用于本地联调。

## 4. 上游请求和 SSE 解析

OpenAI-compatible 流式请求沿用 `/v1/chat/completions`，请求中的模型、消息和 `response_format` 与非流式调用一致，仅增加：

```json
{
  "stream": true
}
```

解析器按标准 SSE 事件边界处理：

- 支持网络读取将一行拆分为多个字节块；
- 支持 `\n` 和 `\r\n`；
- 连续多个 `data:` 行按换行合并；
- 忽略注释行及 `event:`、`id:`、`retry:` 等非数据字段；
- 收到 `data: [DONE]` 后完成；
- 从 `choices[0].delta.content` 提取增量；
- 空 delta 或仅包含角色信息的事件不发送内容；
- HTTP 200 中的上游错误对象映射为安全异常；
- 流提前结束且未收到 `[DONE]` 时视为无效响应；
- 客户端取消或回调发送失败时调用 `StreamCancellation.cancel()`，立即关闭响应流；线程中断只在读取前和事件边界作为辅助停止检查，不能单独解除阻塞读取。

解析器和协议模型放在 `src/main`，测试目录只负责调用和构造输入流。

## 5. 文本流语义

文本流每收到有效增量就调用 `onDelta`，同时在服务端累积完整内容。收到 `[DONE]` 后调用：

```java
observer.onComplete(new ChatResponse(fullContent, provider, model));
```

因此调用方可以实时显示增量，也可以只使用最终 `ChatResponse`，与非流式代码保持一致。未产生任何有效内容时按 `UPSTREAM_INVALID_RESPONSE` 处理。

## 6. 结构化 JSON 流语义

结构化流复用已有 Schema 生成、提示词、`response_format`、严格解析和有限重试能力：

1. 每次尝试先调用 `onAttemptStart(attempt)`；
2. 原始 JSON 文本片段通过 `onDelta` 发送，并在服务端按当前尝试单独累积；
3. `[DONE]` 后才对完整字符串执行 Schema、Jackson 和 Bean Validation；
4. 校验成功时调用 `onComplete(StructuredChatResponse<T>)`；
5. 校验失败且仍可重试时开始新尝试；新的 `attempt-start` 表示此前片段作废；
6. 重试耗尽时通过 `onError` 返回 `AI_INVALID_STRUCTURED_OUTPUT`。

增量 JSON 在完成前不是合法业务对象，调用方不得把 `onDelta` 当作已验证数据。只有 `onComplete` 中的 `data` 可以进入业务逻辑。

## 7. REST SSE 接口

保留现有：

```text
POST /api/ai/chat
Content-Type: application/json
Response: application/json
```

新增：

```text
POST /api/ai/chat/stream
Content-Type: application/json
Response: text/event-stream
```

两者使用同一个 `ChatRequest` 请求体。流式事件类型为：

- `attempt-start`：`{"attempt":1}`；
- `delta`：`ChatStreamChunk`；
- `complete`：最终 `ChatResponse`；
- `error`：`AiStreamError`。

REST 通用入口只暴露文本流，因为 HTTP 请求不能安全传入任意 Java `Class<T>`。结构化流能力保留在通用 Java 服务接口中，由文档摘要等具体业务使用自己的固定 DTO 和专用 SSE 端点进行扩展。

SSE 事件中的错误已经写入 HTTP 200 响应流，因此不能再修改 HTTP 状态码；事件使用与现有异常相同的稳定错误码和安全消息。

## 8. 超时、执行器和资源管理

- 非流式调用继续使用 `read-timeout-ms`；
- 流式调用使用独立的 `stream-read-timeout-ms`，默认 300000 毫秒，含义为上游连续无数据的读取超时；
- REST SSE 使用 `sse-timeout-ms`，默认 0 表示由客户端取消或上游结束控制生命周期；
- 使用有界 `ThreadPoolTaskExecutor`，线程数和队列容量均可配置；拒绝新任务时发送安全的 `STREAM_CAPACITY_EXCEEDED` 错误；
- `SseEmitter` 的 completion、timeout 和 error 回调统一调用 `StreamCancellation.cancel()`；
- 上游响应、输入流和读取器必须使用可关闭资源，所有成功、失败和取消路径均释放连接；
- 不引入轮询监控线程；线程中断仅在非阻塞的读取前和事件边界停止，阻塞读取必须依赖取消句柄关闭当前资源；
- 服务在开始请求前和写入请求体前检查取消状态；获得响应 body 后把它注册到取消句柄，此后取消可以即时解除阻塞读取；
- DNS、连接建立和等待响应头阶段尚无 `Closeable` 可注册，取消不能即时中止这些阶段；`connect-timeout-ms` 只约束底层网络连接建立，等待响应头由 `stream-read-timeout-ms` 约束；
- DNS 解析由 JVM 和操作系统 resolver 控制，不受本项目 `connect-timeout-ms` 严格约束，本项目无法保证 DNS 阶段即时取消或严格的有限等待；
- 空闲读取超时仍映射为 `UPSTREAM_TIMEOUT`，其他网络和 HTTP 错误沿用现有错误分类。

## 9. 代码边界

计划新增或调整以下职责：

- `AiChatService`：同步和流式统一入口；
- `streaming/model`：流片段、错误和事件模型；
- `streaming/ChatStreamObserver`：调用方观察者协议；
- `streaming/OpenAiSseParser`：与业务无关的 SSE 帧解析；
- `OpenAiCompatibleChatService`：构造流请求、解析 OpenAI delta、累积最终结果和结构化重试；
- `MockAiChatService`：可预测的流式测试替身；
- `AiChatController`：文本 SSE 端点；
- `config`：独立流式客户端、超时和有界执行器。

公共类型和解析实现均进入 `src/main`。

## 10. 测试策略

### 10.1 SSE 解析器

- 单事件、多事件和跨读取块；
- `\n`、`\r\n`、多 `data:` 行和注释字段；
- `[DONE]`、提前 EOF、畸形 JSON 和上游错误对象。

### 10.2 文本流服务

- 请求包含 `stream:true`；
- delta 顺序、完整文本和最终 `ChatResponse`；
- 空内容、HTTP 错误、网络错误、空闲超时和取消；
- 所有路径关闭响应资源。

### 10.3 结构化流服务

- 首次生成合法 JSON；
- 分片边界位于 JSON token 中间；
- 首次非法、第二次合法时 attempt 事件、delta 和最终 attempts 正确；
- 重试耗尽、未知字段、Bean Validation 失败；
- 最终类型对象与非流式结果一致。

### 10.4 Web 与兼容性

- 非流式端点行为不变；
- 流式端点使用与非流式相同的请求校验；
- SSE 事件名称、顺序、数据和安全错误；
- Mock 流式行为；
- 完整回归测试和 Java 8 字节码验证。

测试输入、模拟 SSE 输出和期望事件保存到 `src/test/resources/test-data/streaming-chat/`，最终在 `docs/testing/` 生成中文测试报告。

## 11. 验收标准

- 调用方可以在同步和流式方法之间切换而不改变消息或最终响应类型；
- 长输出期间可以持续收到 delta，避免因长期无响应造成的常见超时；
- 文本最终内容与全部 delta 拼接一致；
- 结构化数据只在完整验证后通过 `onComplete` 交付；
- 结构化重试不会把上一尝试的无效片段误认为最终数据；
- 控制器在客户端断开、完成、超时或错误时调用取消句柄；响应 body 已建立时立即停止读取并释放资源，连接建立与等待响应头分别由连接和流式读取超时限制，DNS 阶段则受 JVM/操作系统 resolver 行为约束，不能保证即时取消或严格超时；
- 不泄露模型错误原文、密钥或内部异常；
- 原有接口和全部回归测试保持通过；
- 代码、功能说明、项目导航、测试夹具、测试报告和实施计划完成归档。
