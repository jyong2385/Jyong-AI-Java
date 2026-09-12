# 项目结构与文件职责

本文面向代码阅读者，说明项目主要目录、关键文件、调用关系和推荐扩展位置。新增、删除关键文件或改变文件职责时，应同步更新本文。

## 1. 根目录

| 路径 | 作用 |
|---|---|
| `pom.xml` | Maven 工程、Java 8、Spring Boot 2.7.18 和依赖配置。 |
| `mvnw`、`mvnw.cmd`、`.mvn/` | Maven Wrapper，保证不同环境使用一致的 Maven 版本。 |
| `README.md` | 面向使用者的项目概览、启动、主要接口、配置入口和分类文档导航。 |
| `AGENTS.md` | 每次进入项目时优先完整阅读的协作强制规则摘要。 |
| `.gitignore` | 排除构建产物、IDE 文件、本地配置和密钥文件。 |
| 本地外部配置 | 真实模型配置由项目根目录中被 Git 忽略的 `application-local.yml` 按需提供，不属于仓库导航文件。 |
| `docs/PROJECT_STRUCTURE.md` | 当前项目导航和文件职责说明。 |

## 2. 主代码目录

主代码根目录是 `src/main/java/com/jyong/ai`。

### 2.1 应用入口与配置

| 文件 | 作用 |
|---|---|
| `JyongAiApplication.java` | Spring Boot 启动入口，启用 AI 配置属性。 |
| `config/AiProperties.java` | 集中绑定供应商、同步/流式超时、有界执行器和结构化输出配置，并校验取值范围。 |
| `config/RestTemplateConfig.java` | 创建共享连接超时、分别使用同步和流式读取超时的两个 HTTP 客户端。 |
| `config/AiStreamingConfig.java` | 根据流式线程数和队列配置创建独立的有界 `ThreadPoolTaskExecutor`。 |

### 2.2 通用聊天接口

| 文件 | 作用 |
|---|---|
| `service/AiChatService.java` | 模型调用统一入口；定义同步及观察者式流式的文本和泛型 JSON 调用。 |
| `service/impl/OpenAiCompatibleChatService.java` | OpenAI Chat Completions 兼容实现；负责同步/流请求映射、delta 聚合、`response_format`、结构化重试和安全上游异常分类。 |
| `service/impl/MockAiChatService.java` | 默认本地 Mock 实现，不访问网络；提供可预测的同步流式回调。 |
| `controller/AiChatController.java` | 暴露普通文本 JSON API 与由有界执行器驱动的文本 SSE API。 |
| `model/ChatRequest.java` | 文本聊天请求及 Bean Validation 约束。 |
| `model/ChatResponse.java` | 文本响应、供应商和模型信息。 |
| `model/ErrorResponse.java` | 所有 REST 错误的统一响应结构。 |

### 2.3 流式调用通用能力

目录：`src/main/java/com/jyong/ai/streaming`。公共协议与 SSE 解析均在主代码中，测试目录不承载运行时实现。

| 文件 | 作用 |
|---|---|
| `streaming/ChatStreamObserver.java` | 定义订阅、尝试开始、文本增量、完成和安全错误回调。 |
| `streaming/StreamCancellation.java` | 提供线程安全、幂等的取消句柄，通过关闭已注册资源解除阻塞读取。 |
| `streaming/model/ChatStreamChunk.java` | 保存增量文本、供应商、模型和所属尝试次数。 |
| `streaming/model/AiStreamError.java` | 只保存稳定错误码和安全消息。 |
| `streaming/sse/SseEvent.java` | 表示解析后的单个 SSE `data` 事件。 |
| `streaming/sse/OpenAiSseParser.java` | 处理 UTF-8 SSE 帧、LF/CRLF、多 `data:` 行和 `[DONE]`，不解析业务 JSON。 |
| `streaming/web/ChatSseEvent.java` | 把文本观察者事件适配为具名 `SseEmitter` 事件，并统一终止、取消和资源释放。 |

文本 REST 流调用链：

```text
POST /api/ai/chat/stream
  -> AiChatController
  -> aiStreamingTaskExecutor
  -> AiChatService.chatStream(message, observer)
  -> OpenAI-compatible SSE / Mock 回调
  -> ChatSseEvent
  -> attempt-start / delta / complete 或 error
```

### 2.4 结构化输出通用能力

目录：`src/main/java/com/jyong/ai/structured`。这些代码不依赖文档摘要业务，可供后续其他 AI 功能复用。

| 文件 | 作用 |
|---|---|
| `model/AiResponseType.java` | 描述文本或 JSON 返回类型。 |
| `model/StructuredResponseFormat.java` | 描述 `json-schema`、`json-object` 和 `prompt-only` 供应商协议。 |
| `model/StructuredChatResponse.java` | 保存泛型数据、供应商、模型和实际尝试次数。 |
| `schema/JsonSchemaGenerator.java` | 根据 Jackson 可见的 JavaBean 属性生成确定性 JSON Schema，支持递归 DTO。 |
| `schema/JsonSchemaGenerationException.java` | 表示目标 Java 类型无法生成可靠 Schema。 |
| `schema/JsonSchemaOptional.java` | 标记允许模型省略的局部容错字段。 |
| `schema/JsonSchemaNullable.java` | 使用标准 `anyOf` 为类型或字段生成可空 Schema。 |
| `prompt/StructuredOutputPromptBuilder.java` | 构建首次 JSON 约束提示和安全的纠错重试提示。 |
| `validation/StructuredOutputValidator.java` | 执行完整 JSON、Schema、严格 Jackson 和 Bean Validation 校验。 |
| `validation/StructuredOutputErrorType.java` | 可安全用于重试提示的错误分类。 |
| `validation/StructuredOutputValidationException.java` | 表示单次模型输出校验失败，不保存完整模型原文。 |
| `validation/constraint/CodePointSize.java` | 按 Unicode code point 限制字符串长度的通用校验注解。 |
| `validation/constraint/CodePointSizeValidator.java` | 实现 code point 长度校验，避免 emoji 被按两个字符计算。 |
| `exception/InvalidStructuredOutputRequestException.java` | 表示消息、目标类型、Schema 或配置不合法。 |
| `exception/StructuredOutputException.java` | 表示有限次数内始终无法获得合格 JSON。 |

结构化调用链：

```text
业务代码
  -> AiChatService.chat(message, ResponseType.class)
  -> JsonSchemaGenerator
  -> StructuredOutputPromptBuilder
  -> OpenAI-compatible HTTP 请求
  -> StructuredOutputValidator
  -> StructuredChatResponse<ResponseType>
```

结构化流调用链：

```text
业务代码
  -> AiChatService.chatStream(message, ResponseType.class, observer)
  -> attempt-start / 原始 JSON delta
  -> 完整聚合与 StructuredOutputValidator
  -> StructuredChatResponse<ResponseType> 或下一次 attempt-start
```

### 2.5 文档摘要业务

目录：`src/main/java/com/jyong/ai/document`。

| 文件 | 作用 |
|---|---|
| `controller/DocumentSummaryController.java` | 暴露 `POST /api/ai/document-summary`。 |
| `service/DocumentSummaryService.java` | 文档摘要业务接口。 |
| `service/AiDocumentSummaryService.java` | 校验输入、渲染提示词、调用模型专用泛型 JSON 接口并合并结果。 |
| `prompt/PromptTemplateLoader.java` | 从 classpath 加载摘要提示词并安全替换唯一占位符。 |
| `service/DocumentSummaryMerger.java` | 深拷贝原始树，按节点 ID 宽松合并部分非叶子摘要并保护叶子摘要。 |
| `validation/DocumentSummaryValidator.java` | 校验输入节点唯一性、正文引用和叶子已有摘要。 |
| `validation/InvalidDocumentSummaryRequestException.java` | 文档摘要语义输入错误。 |
| `exception/DocumentSummaryGenerationException.java` | 摘要请求序列化等业务编排失败。 |
| `model/DocumentSummaryRequest.java` | 完整大纲树和节点正文切片请求。 |
| `model/DocumentSummaryResponse.java` | `docSummary` 和最终大纲树响应。 |
| `model/DocumentSummaryModelResponse.java` | 模型专用扁平协议，要求全文摘要并允许节点摘要列表为空。 |
| `model/GeneratedSectionSummary.java` | 模型生成的单个节点 ID 和摘要。 |
| `model/SectionNode.java` | 递归大纲节点。 |
| `model/SectionNodeContent.java` | 节点自身对应的正文切片集合。 |

文档摘要调用链：

```text
DocumentSummaryController
  -> AiDocumentSummaryService
  -> DocumentSummaryValidator.validateRequest
  -> PromptTemplateLoader
  -> AiChatService.chat(prompt, DocumentSummaryModelResponse.class)
  -> DocumentSummaryMerger
```

### 2.6 统一异常处理

| 文件 | 作用 |
|---|---|
| `exception/AiServiceException.java` | 上游鉴权、超时、网络和 HTTP 错误，携带稳定错误码和 HTTP 状态。 |
| `exception/GlobalExceptionHandler.java` | 将参数、上游、结构化输出和摘要领域异常转换成安全 REST 响应。 |

### 2.7 向量化限流能力

目录：`src/main/java/com/jyong/ai/embedding`。

| 文件 | 作用 |
|---|---|
| `embedding/EmbeddingClient.java` | 真实向量化模型客户端端口，按切片批次调用。 |
| `embedding/EmbeddingRateLimiter.java` | 统一限流接口，限制请求速率和在途并发。 |
| `embedding/InMemoryEmbeddingRateLimiter.java` | 基于 JVM 内存的 Semaphore + 单调时间间隔限流实现。 |
| `embedding/RateLimitedEmbeddingClient.java` | 批量切片、共享限流和有限退避重试包装器。 |
| `embedding/EmbeddingTokenEstimator.java` | 由模型接入方提供的 token 估算接口，用于安全动态组批。 |
| `embedding/EmbeddingRateLimitException.java` | 限流等待超时异常。 |
| `embedding/EmbeddingTransientException.java` | 标记可安全有限重试的模型临时异常。 |
| `config/EmbeddingRateLimitProperties.java` | 绑定 `ai.embedding.rate-limit` 配置并校验边界。 |
| `config/EmbeddingRateLimitConfig.java` | 创建应用级共享本地限流器 Bean。 |

## 3. 主资源目录

| 路径 | 作用 |
|---|---|
| `src/main/resources/application.yml` | 可提交的安全默认配置，不保存真实密钥。 |
| `src/main/resources/prompts/document-summary/document-summary-prompt.md` | 文档摘要正式提示词模板。 |

## 4. 测试目录

| 路径 | 作用 |
|---|---|
| `src/test/java/com/jyong/ai` | 与主代码包对应的单元测试、Web 层测试和 HTTP 映射测试。 |
| `src/test/java/com/jyong/ai/structured/schema/fixture` | 仅用于验证 Schema 生成行为的 DTO。 |
| `src/test/java/com/jyong/ai/streaming` | 取消句柄、公共模型和 SSE 解析器测试。 |
| `src/test/resources/test-data/document-summary/request.json` | 文档摘要输入样例。 |
| `src/test/resources/test-data/document-summary/model-response.json` | 模拟模型返回数据。 |
| `src/test/resources/test-data/document-summary/expected-response.json` | 期望业务响应。 |
| `src/test/resources/test-data/streaming-chat/*.txt` | SSE 协议边界及 OpenAI-compatible 文本、结构化尝试输入。 |
| `src/test/resources/test-data/streaming-chat/expected-events.json` | 记录输入夹具对应的预期尝试、delta、最终文本和结构化结果。 |

测试目录不得保存可供生产复用的 Schema、解析、校验或重试实现。

## 5. 协作与文档目录

| 路径 | 用途与关键入口 |
|---|---|
| `AGENTS.md` | 项目协作强制规则摘要；开始任务时优先完整阅读。 |
| `docs/standards/` | 长期遵守的开发、文档与协作规范；入口为 `AI_DEVELOPMENT_GUIDE.md`。 |
| `docs/designs/` | 通用能力、架构与重要功能的技术设计；包括 `2026-08-01-ai-development-governance-design.md`、`2026-08-01-structured-ai-output-design.md`、`2026-08-01-streaming-ai-chat-design.md`。 |
| `docs/features/` | 已实现功能的使用方式、流程与边界；入口为 `streaming-ai-chat.md`、`structured-output.md`、`document-summary.md`。 |
| `docs/plans/` | 中文实施计划、执行复选框与完成证据；可参考 `2026-08-01-structured-ai-output.md`。 |
| `docs/testing/` | 重要功能的测试输入、输出、环境与结果报告；目录说明见 `README.md`。 |
| `docs/templates/` | 可复用文档模板；入口为 `TEST_REPORT_TEMPLATE.md`。 |

README 保持项目概览和使用入口。算法、协议、重试机制、合并规则与测试矩阵应分别归入上述分类文档，并保持链接可用。

## 6. 推荐扩展入口

- 新增模型供应商：实现 `AiChatService`，复用 `structured` 包的 Schema、提示词和校验能力。
- 新增流式模型供应商：同时实现两个 `chatStream` 重载，遵守取消句柄、单终态、安全错误和结构化 attempt 重置语义。
- 新增固定结构化 SSE 业务：定义明确的请求/响应 DTO 和专用端点，不允许 HTTP 客户端选择任意 Java 类型。
- 新增 JSON 返回 DTO：使用标准 JavaBean、具体泛型、Bean Validation 和递归 `@Valid`。
- 新增业务结构约束：在通用结构校验之后增加独立业务 Validator，不要把业务规则写入通用 Schema 工具。
- 新增提示词：放入 `src/main/resources/prompts/<业务名称>/`，通过专用加载器读取。
- 新增测试数据：放入 `src/test/resources/test-data/<业务名称>/`，不得混入生产资源。
- 新增重要功能：先在 `docs/designs` 保存中文设计，再在 `docs/plans` 保存中文实施计划；已实现功能的使用方式与边界归入 `docs/features/`。
