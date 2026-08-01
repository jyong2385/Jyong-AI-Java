# 通用流式模型调用实施计划

> **执行要求：** 按任务顺序使用测试驱动开发；每项先编写并运行失败测试，再实现最小生产代码、运行聚焦测试并提交。全部完成后生成中文测试报告并独立审查。

**目标：** 在保留现有非流式 API 的基础上，为文本和结构化 JSON 增加可取消、可重试、可通过 SSE 暴露的通用流式调用能力。

**架构：** `AiChatService` 新增观察者式流方法，OpenAI-compatible 实现使用独立 `RestTemplate.execute` 读取 SSE。文本流逐段发送并返回原 `ChatResponse`；结构化流逐段通知、完整聚合并通过现有 Schema 校验后返回原 `StructuredChatResponse<T>`。Web 层用有界执行器驱动 `SseEmitter`。

**技术栈：** Java 8、Spring Boot 2.7.18、Spring MVC、RestTemplate、SseEmitter、Jackson、JUnit 5、MockRestServiceServer

## 全局约束

- 不修改现有 `chat(String)` 和 `chat(String, Class<T>)` 的调用语义。
- 流式与非流式使用相同消息和目标类型，`onComplete` 返回相同 DTO。
- 结构化增量在完成校验前不得作为业务数据使用。
- 公共协议、解析器、配置和运行时实现全部放在 `src/main`。
- 测试数据放在 `src/test/resources/test-data/streaming-chat/`。
- 所有流、HTTP 响应和取消路径必须关闭资源。
- 错误事件不得包含模型原文、密钥或内部异常详情。
- 保持 Java 8 字节码 major version 52。

---

### Task 1：流式公共协议与 SSE 解析器

**文件：**

- 创建：`src/main/java/com/jyong/ai/streaming/ChatStreamObserver.java`
- 创建：`src/main/java/com/jyong/ai/streaming/StreamCancellation.java`
- 创建：`src/main/java/com/jyong/ai/streaming/model/ChatStreamChunk.java`
- 创建：`src/main/java/com/jyong/ai/streaming/model/AiStreamError.java`
- 创建：`src/main/java/com/jyong/ai/streaming/sse/SseEvent.java`
- 创建：`src/main/java/com/jyong/ai/streaming/sse/OpenAiSseParser.java`
- 测试：`src/test/java/com/jyong/ai/streaming/sse/OpenAiSseParserTests.java`
- 夹具：`src/test/resources/test-data/streaming-chat/*.txt`

**核心接口：**

```java
public interface ChatStreamObserver<T> {
    void onSubscribe(StreamCancellation cancellation);
    void onAttemptStart(int attempt);
    void onDelta(ChatStreamChunk chunk);
    void onComplete(T response);
    void onError(AiStreamError error);
}
```

`onSubscribe` 是调用方必须实现的取消契约：服务在读取上游前交付 `StreamCancellation`，调用方在不再消费流时调用句柄的 `cancel()`；响应 body 已注册后，取消通过关闭资源解除阻塞读取。取消状态由该句柄维护，不属于观察者接口。

- [x] 编写解析器失败测试：LF/CRLF、跨读取块、多 `data:` 行、注释字段、`[DONE]`、提前 EOF 和畸形事件。
- [x] 运行 `./mvnw -Dtest=OpenAiSseParserTests test`，确认因生产类型不存在而失败。
- [x] 实现不可变公共模型、观察者协议和逐事件 SSE 解析器；解析器只处理 SSE 帧，不耦合 OpenAI JSON。
- [x] 运行聚焦测试，确认所有解析与关闭边界通过。
- [x] 提交：`feat: add reusable SSE stream protocol`。

### Task 2：配置与文本流 OpenAI-compatible 调用

**文件：**

- 修改：`src/main/java/com/jyong/ai/config/AiProperties.java`
- 修改：`src/main/java/com/jyong/ai/config/RestTemplateConfig.java`
- 修改：`src/main/resources/application.yml`
- 修改：`src/main/java/com/jyong/ai/service/AiChatService.java`
- 修改：`src/main/java/com/jyong/ai/service/impl/OpenAiCompatibleChatService.java`
- 测试：`src/test/java/com/jyong/ai/config/AiPropertiesTests.java`
- 测试：`src/test/java/com/jyong/ai/service/impl/OpenAiCompatibleChatServiceTests.java`

**新增入口：**

```java
void chatStream(String message, ChatStreamObserver<ChatResponse> observer);
```

- [x] 编写失败测试：流请求包含 `stream:true`，按顺序发送 delta，最终内容等于 delta 拼接，且 `[DONE]` 后完成。
- [x] 编写失败测试：空内容、提前 EOF、HTTP 错误、上游错误对象、取消和读取异常均得到安全错误并关闭资源。
- [x] 编写配置失败测试：`stream-read-timeout-ms` 默认 300000，并能通过属性覆盖。
- [x] 运行聚焦测试，确认旧实现失败。
- [x] 新增独立流式 RestTemplate，复用连接超时并使用流式读取超时。
- [x] 扩展请求 DTO 的 `stream` 字段；实现 OpenAI delta JSON 映射、文本累积、完成和安全错误通知。
- [x] 保留非流式请求 JSON 不出现 `stream` 字段，运行新旧聚焦测试。
- [x] 提交：`feat: stream OpenAI-compatible text responses`。

### Task 3：结构化 JSON 流式校验与重试

**文件：**

- 修改：`src/main/java/com/jyong/ai/service/AiChatService.java`
- 修改：`src/main/java/com/jyong/ai/service/impl/OpenAiCompatibleChatService.java`
- 测试：`src/test/java/com/jyong/ai/service/impl/OpenAiCompatibleChatServiceTests.java`

**新增入口：**

```java
<T> void chatStream(
        String message,
        Class<T> responseType,
        ChatStreamObserver<StructuredChatResponse<T>> observer);
```

- [x] 编写失败测试：JSON token 跨多个 delta 时完整聚合、校验并返回类型对象。
- [x] 编写失败测试：首次非法 JSON、第二次合法时产生两次 `attempt-start`，最终 `attempts=2`。
- [x] 编写失败测试：重试耗尽、Schema/Bean Validation 错误和取消时不交付未验证 `data`。
- [x] 运行聚焦测试确认失败。
- [x] 复用 Schema、提示词、`response_format` 和验证器，实现每次尝试独立缓冲及有限重试。
- [x] 保证仅结构化内容错误重试，上游 HTTP/网络错误不重试。
- [x] 运行全部服务聚焦测试并提交：`feat: stream structured AI responses`。

### Task 4：Mock 流和 REST SSE 端点

**文件：**

- 创建：`src/main/java/com/jyong/ai/config/AiStreamingConfig.java`
- 创建：`src/main/java/com/jyong/ai/streaming/web/ChatSseEvent.java`
- 修改：`src/main/java/com/jyong/ai/service/impl/MockAiChatService.java`
- 修改：`src/main/java/com/jyong/ai/controller/AiChatController.java`
- 测试：`src/test/java/com/jyong/ai/service/impl/MockAiChatServiceTests.java`
- 测试：`src/test/java/com/jyong/ai/controller/AiChatControllerTests.java`

**HTTP 接口：**

```text
POST /api/ai/chat/stream
Content-Type: application/json
Accept: text/event-stream
```

- [x] 编写 Mock 失败测试，验证 delta 与最终响应一致，结构化流返回空 JavaBean 的既有 Mock 语义。
- [x] 编写 Web 失败测试，验证与非流式相同的请求校验，以及 `attempt-start -> delta -> complete` SSE 顺序和安全 error 事件。
- [x] 编写取消/超时/执行器拒绝测试，验证取消句柄生效、排队任务移除且不泄露异常。
- [x] 运行聚焦测试确认失败。
- [x] 实现有界流式执行器、SSE 事件适配器和流式控制器端点。
- [x] 实现 Mock 流式方法并运行控制器、Mock 与完整测试。
- [x] 提交：`feat: expose streaming chat SSE endpoint`。

### Task 5：文档、测试报告与最终验证

**文件：**

- 创建：`docs/features/streaming-ai-chat.md`
- 创建：`docs/testing/2026-08-01-streaming-ai-chat-test-report.md`
- 修改：`README.md`
- 修改：`docs/PROJECT_STRUCTURE.md`
- 修改：`docs/plans/2026-08-01-streaming-ai-chat.md`

- [x] 使用测试夹具记录上游 SSE 输入、预期 delta、最终文本及结构化结果。
- [x] 编写功能说明，明确 Java API、REST SSE 协议、结构化完成语义、重试、取消、超时和 Mock 边界。
- [x] README 只增加流式接口概览和详细文档链接；项目导航补充所有新增目录与关键文件职责。
- [x] 运行全部 Markdown 相对链接检查并记录统计。
- [x] 运行 `./mvnw clean test`，记录测试总数、失败、错误和跳过数。
- [x] 运行 `javap -verbose target/classes/com/jyong/ai/JyongAiApplication.class`，确认 major version 52。
- [x] 运行 `git diff --check`、忽略规则和三范围敏感信息扫描。
- [x] 按模板生成中文测试报告，记录完整可复现命令、输入、期望输出、实际输出和限制。
- [ ] 独立审查所有变更，修复 Critical 和 Important 后重新验证。
- [x] 更新计划复选框和完成记录。
- [x] 提交：`docs: document streaming AI chat`。

## 完成记录

Task 1—4 的流式协议、OpenAI-compatible 文本与结构化调用、取消机制、Mock 和 REST SSE 端点已经完成。Task 5 新增[流式 AI 聊天功能说明](../features/streaming-ai-chat.md)、[中文测试报告](../testing/2026-08-01-streaming-ai-chat-test-report.md)以及上游 SSE/期望事件夹具，并更新 README 和项目结构导航。

最终验证结果：`./mvnw clean test` 构建成功，148 项测试全部通过，失败 0、错误 0、跳过 0；`JyongAiApplication.class` 为 Java 8 `major version: 52`；检查 24 个 Markdown 文件中的 41 个相对链接，失效 0；`git diff --check main -- .` 无空白错误；`application-local.yml`、`.codex/` 和 `.superpowers/` 未被跟踪，本地配置未进入 `target`；Git 索引文件、`main` 到工作树差异和构建产物三个敏感信息扫描范围计数均为 0。Task 5 提交使用 `docs: document streaming AI chat`。

独立审查由主代理在全部任务汇总后执行，因此相应复选框保持未勾选；审查结论及必要复验应由主代理补充到本记录。
