# Jyong AI Java 学习项目

这是一个基于 Java 8 / Spring Boot 的 AI 技术学习项目。项目通过自己的服务接口隔离模型供应商：默认使用无需 API Key 的本地 Mock，也可切换到兼容 OpenAI Chat Completions 协议的真实服务。

## 技术栈

- Java 8（也可使用更高版本 JDK 编译运行）
- Spring Boot 2.7.18、Spring MVC、Bean Validation、RestTemplate
- Maven 3.9.7 Wrapper
- JUnit 5、MockMvc、MockRestServiceServer

Spring Boot 3.x 要求 Java 17，因此本项目使用兼容 Java 8 的 Spring Boot 2.7.18。

## 快速开始

运行测试：

```bash
./mvnw test
```

启动应用。默认 `ai.provider=mock`，不访问网络也不需要 API Key：

```bash
./mvnw spring-boot:run
```

调用文本聊天接口：

```bash
curl -X POST http://localhost:8080/api/ai/chat \
  -H 'Content-Type: application/json' \
  -d '{"message":"你好，请介绍一下大语言模型"}'
```

流式文本接口为 `POST /api/ai/chat/stream`，接收相同请求体并返回具名 SSE 事件；事件概览见下表，完整协议、取消与超时边界见[流式 AI 聊天功能说明](docs/features/streaming-ai-chat.md)。

## 主要接口与运行边界

| 接口或能力 | 用途 | 详细说明 |
|---|---|---|
| `POST /api/ai/chat` | 发送普通文本聊天请求。 | [项目结构导航](docs/PROJECT_STRUCTURE.md) |
| `POST /api/ai/chat/stream` | 依次返回 `attempt-start`、`delta` 与 `complete`，失败时返回安全的 `error` SSE 事件。 | [流式 AI 聊天功能说明](docs/features/streaming-ai-chat.md) |
| `AiChatService.chat(message, ResponseType.class)` | 以具体 Java 类型请求结构化 JSON。 | [结构化输出功能说明](docs/features/structured-output.md) |
| `AiChatService.chatStream(...)` | 通过观察者接收文本或结构化增量，并以相同 DTO 完成。 | [流式 AI 聊天功能说明](docs/features/streaming-ai-chat.md) |
| `POST /api/ai/document-summary` | 根据大纲树和正文切片生成全文摘要，并尝试补充非叶子节点摘要。 | [文档大纲摘要功能说明](docs/features/document-summary.md) |

默认 Mock 可用于应用启动、文本接口和类型调用的连通性演示。其泛型 JSON 调用只会反射创建空 JavaBean，不生成 Schema、不执行 JSON 或 Bean Validation，也不重试；文档摘要接口因此可能返回 `docSummary: null`。要获得真实、受结构化约束的模型结果，应配置 `ai.provider=openai-compatible`；具体协议、校验和重试边界见对应功能说明。

## 配置入口

可提交的安全默认配置位于 [src/main/resources/application.yml](src/main/resources/application.yml)。密钥必须通过环境变量或被 Git 忽略的项目根目录 `application-local.yml` 提供，不能写入代码、提交到 Git 或输出到日志。使用 `application-local.yml` 时必须激活 `local` profile；仅创建该文件不会使配置生效：

```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

常用环境变量：

| 变量 | 默认值 | 说明 |
|---|---|---|
| `AI_PROVIDER` | `mock` | `mock` 或 `openai-compatible` |
| `AI_BASE_URL` | `https://api.openai.com` | 兼容服务根地址 |
| `AI_API_KEY` | 空 | 真实服务密钥 |
| `AI_MODEL` | `gpt-3.5-turbo` | 服务支持的模型名称 |
| `AI_CONNECT_TIMEOUT_MS` | `5000` | 连接超时毫秒数 |
| `AI_READ_TIMEOUT_MS` | `30000` | 响应读取超时毫秒数 |
| `AI_STREAM_READ_TIMEOUT_MS` | `300000` | 流式上游响应的网络空闲超时毫秒数 |
| `AI_STREAM_SSE_TIMEOUT_MS` | `0` | 下游 SSE 生命周期超时；`0` 表示不设置服务端超时 |
| `AI_STREAM_CORE_POOL_SIZE` | `2` | 流式执行器核心线程数 |
| `AI_STREAM_MAX_POOL_SIZE` | `8` | 流式执行器最大线程数 |
| `AI_STREAM_QUEUE_CAPACITY` | `32` | 流式执行器等待队列容量 |
| `AI_STRUCTURED_MAX_ATTEMPTS` | `3` | 结构化输出总尝试次数，范围 1—5 |
| `AI_STRUCTURED_RESPONSE_FORMAT` | `json-object` | `json-schema`、`json-object` 或 `prompt-only` |

使用 OpenAI 兼容服务的最小示例：

```bash
export AI_PROVIDER=openai-compatible
export AI_API_KEY=your-api-key
export AI_BASE_URL=https://api.openai.com
export AI_MODEL=gpt-3.5-turbo
./mvnw spring-boot:run
```

## 文档导航

- [协作规则](AGENTS.md)：进入项目时优先阅读的强制摘要。
- [项目结构与扩展入口](docs/PROJECT_STRUCTURE.md)：代码阅读和目录导航。
- [开发协作规范](docs/standards/AI_DEVELOPMENT_GUIDE.md)：计划、分支、提交、测试和文档规则。
- [技术设计](docs/designs/)：架构与重要功能设计；例如 [AI 协作开发治理设计](docs/designs/2026-08-01-ai-development-governance-design.md)。
- [功能说明](docs/features/)：已实现功能的使用方式和边界，包括 [流式 AI 聊天](docs/features/streaming-ai-chat.md)、[结构化输出](docs/features/structured-output.md) 与 [文档大纲摘要](docs/features/document-summary.md)。
- [实施计划](docs/plans/)：中文计划、执行复选框和完成证据。
- [测试报告](docs/testing/README.md)：重要功能的可复核测试记录。
- [文档模板](docs/templates/TEST_REPORT_TEMPLATE.md)：测试报告等可复用模板。
