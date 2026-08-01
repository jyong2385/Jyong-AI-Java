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

详细设计与实施记录分别位于：

- `docs/superpowers/specs/`
- `docs/plans/`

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

不同服务支持的模型名称会变化，请以你所使用服务的文档为准。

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

接口会根据完整大纲树、节点正文切片和已有叶子摘要，通过一次 AI 调用生成全部非叶子节点摘要与全文摘要：

```bash
curl -X POST http://localhost:8080/api/ai/document-summary \
  -H 'Content-Type: application/json' \
  --data-binary @src/test/resources/test-data/document-summary/request.json
```

服务返回前会严格校验根节点数量、节点 ID、标题、顺序、层级和叶子摘要。模型修改结构、返回非 JSON、生成空摘要或超过长度限制时，接口返回 `502 AI_INVALID_SUMMARY_RESPONSE`，不会暴露模型原文。

相关资源：

- 优化提示词：`src/main/resources/prompts/document-summary/document-summary-prompt.txt`
- 请求测试数据：`src/test/resources/test-data/document-summary/request.json`
- 模型响应数据：`src/test/resources/test-data/document-summary/model-response.json`
- 期望结果数据：`src/test/resources/test-data/document-summary/expected-response.json`

当前版本将整份输入一次性发送给模型，适合能放入模型上下文窗口的文档。超长文档的分层批处理不在本阶段范围内。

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
