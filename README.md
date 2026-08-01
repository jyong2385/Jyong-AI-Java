# Jyong AI Java 学习项目

这是一个面向 AI 技术学习的 Java 8 / Spring Boot 基础项目。它用项目自己的接口隔离具体模型供应商，默认无需 API Key 即可运行，也可以切换到任何支持 OpenAI Chat Completions 协议的服务。

## 技术栈

- Java 8（也可使用更高版本 JDK 编译运行）
- Spring Boot 2.7.18
- Maven 3.9.7 Wrapper
- Spring MVC、Bean Validation、RestTemplate
- JUnit 5、MockMvc、MockRestServiceServer

Spring Boot 3.x 要求 Java 17，因此本项目使用兼容 Java 8 的 Spring Boot 2.7.18。

## 项目结构

```text
src/main/java/com/jyong/ai/
├── config/       # AI 配置和 HTTP 客户端
├── controller/   # REST API
├── exception/    # 统一异常与错误响应
├── model/        # 项目自己的请求/响应模型
└── service/      # 通用接口及 Mock/OpenAI 兼容实现
```

详细设计、功能说明与实施记录分别位于：

- `docs/designs/`
- `docs/features/`
- `docs/plans/`

更完整的目录、关键文件职责和扩展入口请阅读 [`docs/PROJECT_STRUCTURE.md`](docs/PROJECT_STRUCTURE.md)。

## 快速开始

运行测试：

```bash
./mvnw test
```

启动应用（默认使用本地 Mock）：

```bash
./mvnw spring-boot:run
```

调用聊天接口：

```bash
curl -X POST http://localhost:8080/api/ai/chat \
  -H 'Content-Type: application/json' \
  -d '{"message":"你好，请介绍一下大语言模型"}'
```

示例响应：

```json
{
  "content": "Mock AI 收到消息：你好，请介绍一下大语言模型",
  "provider": "mock",
  "model": "mock-model"
}
```

## 使用 OpenAI 兼容服务

密钥必须通过环境变量或外部配置提供，严禁写入代码、提交到 Git 或输出到日志。

```bash
export AI_PROVIDER=openai-compatible
export AI_API_KEY=your-api-key
export AI_BASE_URL=https://api.openai.com
export AI_MODEL=gpt-3.5-turbo
./mvnw spring-boot:run
```

支持的环境变量：

| 变量 | 默认值 | 说明 |
|---|---|---|
| `AI_PROVIDER` | `mock` | `mock` 或 `openai-compatible` |
| `AI_BASE_URL` | `https://api.openai.com` | OpenAI 兼容服务根地址 |
| `AI_API_KEY` | 空 | 真实服务密钥 |
| `AI_MODEL` | `gpt-3.5-turbo` | 服务支持的模型名称 |
| `AI_CONNECT_TIMEOUT_MS` | `5000` | 连接超时毫秒数 |
| `AI_READ_TIMEOUT_MS` | `30000` | 响应读取超时毫秒数 |
| `AI_STRUCTURED_MAX_ATTEMPTS` | `3` | JSON 格式错误时的总尝试次数，范围 1—5 |
| `AI_STRUCTURED_RESPONSE_FORMAT` | `json-object` | `json-schema`、`json-object` 或 `prompt-only` |

不同服务支持的模型名称会变化，请以你所使用服务的文档为准。

## 文本与 JSON 结构化调用

普通文本调用保持原有接口：

```java
ChatResponse response = aiChatService.chat("解释什么是 RAG");
```

需要 JSON 时，调用方直接传入目标 Java 类：

```java
StructuredChatResponse<YourResponse> response =
        aiChatService.chat(prompt, YourResponse.class);
YourResponse data = response.getData();
```

在 `ai.provider=openai-compatible` 模式下，框架会根据 `YourResponse.class` 生成 JSON Schema，并依次执行完整 JSON 解析、Schema 校验、未知字段拒绝、严格反序列化和 Bean Validation。只有模型内容格式或结构错误才会重试；鉴权、网络、超时和上游 HTTP 错误会立即返回。

默认 Mock 模式也接受泛型 JSON 调用，但仅通过反射创建空 DTO，用于接口连通和类型调用演示；它不生成 Schema，不执行校验或重试，也不保证返回业务有效数据。

Schema 工具也可以独立使用：

```java
JsonNode schema = jsonSchemaGenerator.generate(YourResponse.class);
```

在 OpenAI-compatible 模式下，系统不会删除 Markdown 围栏、补全括号或丢弃未知字段来“修复”模型输出，以免把错误数据伪装成有效结果。

## 错误响应

无效请求与上游服务错误都会返回统一结构：

```json
{
  "code": "INVALID_REQUEST",
  "message": "message 不能为空",
  "timestamp": "2026-08-01T01:00:00Z"
}
```

项目不会把 API Key、上游完整响应或内部异常堆栈返回给客户端。

## 文档大纲摘要生成

在 `ai.provider=openai-compatible` 模式下，接口会根据完整大纲树、节点正文切片和已有叶子摘要生成必填全文摘要，并尽力生成非叶子节点摘要。正常情况下只调用一次；JSON 格式或通用结构错误时会在配置上限内重试：

```bash
curl -X POST http://localhost:8080/api/ai/document-summary \
  -H 'Content-Type: application/json' \
  --data-binary @src/test/resources/test-data/document-summary/request.json
```

默认 Mock 模式仅反射创建空的模型 DTO；该接口可能返回 `docSummary: null`，不能用于验证文档摘要功能。请切换到 OpenAI-compatible 服务后再验证实际摘要结果。

真实模型只返回 `docSummary` 和扁平的 `sectionSummaries`。服务端按 `sectionNodeId` 把有效的非叶子摘要合并到原始树副本；节点摘要可以部分缺失或全部缺失，未知 ID、叶子 ID、空摘要和超长摘要会被忽略。原始节点、标题、顺序、层级和叶子摘要不会由模型决定。

在 OpenAI-compatible 模式下，`docSummary` 必须非空；缺失、空值或结构化输出重试耗尽时返回 `502 AI_INVALID_STRUCTURED_OUTPUT`，不会暴露模型原文。

相关资源：

- 优化提示词：`src/main/resources/prompts/document-summary/document-summary-prompt.txt`
- 请求测试数据：`src/test/resources/test-data/document-summary/request.json`
- 模型响应数据：`src/test/resources/test-data/document-summary/model-response.json`
- 期望结果数据：`src/test/resources/test-data/document-summary/expected-response.json`

当前版本每次尝试都会将整份输入发送给模型，适合能放入模型上下文窗口的文档。超长文档的分层批处理不在本阶段范围内。

本地使用被 Git 忽略的 `application-local.yml` 启动 DeepSeek 等兼容服务：

```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

请确保本地配置文件位于项目根目录，且不要把密钥写入 `src/main/resources`。

## 后续学习建议

建议按以下顺序扩展，每次开发前先在 `docs/plans/` 新建计划：

1. 多轮对话与上下文窗口
2. 流式输出（SSE）
3. Prompt 模板与结构化输出
4. Embedding 与向量检索（RAG）
5. Tool Calling 与 Agent
