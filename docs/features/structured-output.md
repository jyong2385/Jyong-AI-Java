# 结构化输出

## 功能概览

在 `ai.provider=openai-compatible` 模式下，结构化输出让 Java 调用方以目标类型约束模型返回 JSON。框架根据该类型生成 JSON Schema，向 OpenAI 兼容服务发送约束，并在本地严格解析、校验后才返回类型化结果。普通文本调用不受影响。

该能力由 `AiChatService` 提供。默认的本地 Mock 服务也接受泛型 JSON 调用，但仅反射构造空 JavaBean 并返回，用于接口连通和类型调用演示；它不生成 Schema，不执行 JSON、Bean Validation 或重试，且不保证业务数据有效。

## 调用方式

保留普通文本接口：

```java
ChatResponse response = aiChatService.chat("解释什么是 RAG");
```

需要 JSON 时传入具体 JavaBean 类型：

```java
StructuredChatResponse<YourResponse> response =
        aiChatService.chat("请按约定返回结果", YourResponse.class);
YourResponse data = response.getData();
```

`StructuredChatResponse<T>` 还提供实际使用的 `provider`、`model` 和 `attempts`。在 OpenAI-compatible 模式下，目标类型必须是可反序列化的具体类型；消息不能为空，且长度不能超过 4000 个字符。

## OpenAI-compatible 模式的输出约束与校验

Schema 依据 Jackson 可见的 JavaBean 属性生成，支持基本标量、枚举、数组或集合、嵌套 JavaBean、字符串键 Map 及递归对象。目标类型中无法安全表达的结构会在发起模型调用前失败。

模型内容必须恰好是一个 JSON 值：不接受 Markdown 代码围栏、解释文字、尾随内容或未知字段。框架依次进行 JSON 解析、Schema 校验、严格 Jackson 反序列化和 Bean Validation（包括 `@Valid` 递归校验）。它不会删除围栏、补全括号、强制类型转换或丢弃字段来修复输出。

## OpenAI-compatible 模式的兼容与重试

`ai.structured-output.response-format` 可选：

- `json-schema`：发送包含 Schema 的 OpenAI 兼容 `response_format`。
- `json-object`：发送 JSON 对象模式，并在提示词中附带 Schema；这是默认值。
- `prompt-only`：不发送 `response_format`，仍由提示词和本地校验保证结果边界。

格式或通用结构校验失败时，框架最多按 `ai.structured-output.max-attempts`（1—5，默认 3）重新请求，并在重试提示中仅给出安全的错误分类与同一份 Schema。鉴权、网络、超时和上游 HTTP 错误不会触发格式重试。

请求参数或类型不合法时，对外返回 HTTP 400 与 `INVALID_STRUCTURED_OUTPUT_REQUEST`；尝试耗尽时返回 HTTP 502 与 `AI_INVALID_STRUCTURED_OUTPUT`。错误响应不会包含模型原文、密钥或内部堆栈。

## 相关设计

- [结构化输出技术设计](../designs/2026-08-01-structured-ai-output-design.md)
- [项目结构导航](../PROJECT_STRUCTURE.md)
