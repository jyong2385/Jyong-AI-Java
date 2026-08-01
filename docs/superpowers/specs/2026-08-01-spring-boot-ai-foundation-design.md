# Spring Boot AI 学习项目基础设计

## 1. 目标

初始化一个基于 Java 8、Maven 和 Spring Boot 2.7.x 的 AI 技术学习项目。项目提供稳定的通用聊天接口，同时包含无需密钥即可运行的本地模拟实现，以及可调用 OpenAI 兼容 API 的真实实现。

第一阶段聚焦于可运行、可测试、可扩展的最小骨架，不引入数据库、鉴权、流式响应、向量检索或 Agent 编排。

## 2. 固定技术选型

- Java：8
- Spring Boot：2.7.18（Spring Boot 2.x 最终版本，兼容 Java 8）
- 构建工具：Maven
- Maven 坐标：`com.jyong:jyong-ai`
- 根包名：`com.jyong.ai`
- Web：Spring MVC
- 校验：Bean Validation
- 配置：Spring Boot Configuration Properties
- 测试：JUnit 5、Spring Boot Test、MockMvc
- HTTP 客户端：Spring `RestTemplate`

选择 `RestTemplate` 是为了保持 Java 8 和 Spring Boot 2.7 的兼容性并控制依赖规模。HTTP 调用被封装在实现类内部，未来可替换客户端而不改变业务接口。

## 3. 架构

```text
HTTP 请求
   ↓
AiChatController
   ↓
AiChatService（项目内部通用接口）
   ├── MockAiChatService（默认）
   └── OpenAiCompatibleChatService
             ↓
      OpenAI 兼容 /v1/chat/completions
```

Controller 仅负责 HTTP 协议、输入校验和状态码。Service 接口描述项目自己的聊天能力。各供应商实现负责把内部模型转换成外部协议，再把外部响应转换回内部模型。

## 4. 目录与组件

```text
src/main/java/com/jyong/ai/
├── JyongAiApplication.java
├── config/
│   ├── AiProperties.java
│   └── RestTemplateConfig.java
├── controller/
│   └── AiChatController.java
├── exception/
│   ├── AiServiceException.java
│   └── GlobalExceptionHandler.java
├── model/
│   ├── ChatRequest.java
│   ├── ChatResponse.java
│   └── ErrorResponse.java
└── service/
    ├── AiChatService.java
    └── impl/
        ├── MockAiChatService.java
        └── OpenAiCompatibleChatService.java
```

- `AiChatController`：提供 `POST /api/ai/chat`。
- `AiChatService`：定义与供应商无关的 `chat` 能力。
- `MockAiChatService`：默认实现，生成确定性回复，保证项目开箱即用。
- `OpenAiCompatibleChatService`：调用 OpenAI Chat Completions 兼容协议。
- `AiProperties`：集中承载 provider、地址、模型、密钥和超时配置。
- `GlobalExceptionHandler`：输出一致的 JSON 错误结构。

## 5. API 设计

### 请求

`POST /api/ai/chat`

```json
{
  "message": "你好，请介绍一下机器学习"
}
```

`message` 必填，去除首尾空白后不能为空，并限制合理的最大长度。

### 成功响应

```json
{
  "content": "...",
  "provider": "mock",
  "model": "mock-model"
}
```

### 错误响应

```json
{
  "code": "INVALID_REQUEST",
  "message": "message 不能为空",
  "timestamp": "2026-08-01T12:00:00Z"
}
```

参数错误返回 400，上游鉴权错误返回 502，上游超时返回 504，其他上游异常返回 502。响应不泄露 API Key、完整上游响应或内部堆栈。

## 6. 配置与实现选择

默认配置使用 mock：

```yaml
ai:
  provider: mock
  openai-compatible:
    base-url: ${AI_BASE_URL:https://api.openai.com}
    api-key: ${AI_API_KEY:}
    model: ${AI_MODEL:gpt-3.5-turbo}
    connect-timeout-ms: ${AI_CONNECT_TIMEOUT_MS:5000}
    read-timeout-ms: ${AI_READ_TIMEOUT_MS:30000}
```

实现类通过条件配置装配：`mock` 选择本地实现，`openai-compatible` 选择真实实现。选择真实实现但未配置 API Key 时，应用启动失败并给出明确配置提示，避免请求阶段才发现错误。

API Key 只通过环境变量或外部配置注入，不提交到仓库，不写入日志。

## 7. OpenAI 兼容协议边界

第一版只发送最小 Chat Completions 请求：模型名、单条 user message，不支持流式输出、工具调用、图片、多轮会话存储或供应商专有字段。

响应只读取首个 choice 的 message content。响应为空、结构异常、网络失败或非成功 HTTP 状态均转换为 `AiServiceException`，由全局异常处理器映射为统一错误响应。

## 8. 测试策略

开发采用测试驱动方式：先编写会因能力缺失而失败的测试，再实现最小代码使其通过。

- Controller 测试：合法请求、空消息和缺失字段。
- Mock Service 测试：返回确定性内容与正确的 provider/model。
- OpenAI 兼容实现测试：验证请求映射、响应映射和上游异常转换；使用本地模拟 HTTP 服务，不依赖真实网络和 API Key。
- 应用上下文测试：默认 mock 配置可成功启动。
- 最终验证：执行 `mvn test`，并在可行时启动应用完成本地 HTTP 冒烟测试。

## 9. 文档与计划先行规则

- 每次开发工作开始前先创建计划，并将计划保存到 `docs/plans/`。
- 计划包含背景、目标、非目标、实施步骤、涉及文件、测试命令和完成记录。
- 架构或产品设计保存在 `docs/superpowers/specs/`。
- README 记录环境要求、启动命令、mock 示例、真实 API 配置方式和 curl 示例。
- 计划描述可验证的决策和执行依据，不记录隐藏的逐步思维过程。

## 10. 完成标准

- Java 8 和 Maven 环境下可编译、测试和启动。
- 未设置任何 API Key 时，默认 mock 模式可完成聊天请求。
- 配置 OpenAI 兼容参数后，可在不修改业务代码的情况下切换真实实现。
- 输入错误和上游错误返回一致、安全的 JSON。
- 自动化测试覆盖核心成功与失败路径。
- README 与落盘实施计划足以让学习者复现操作。
