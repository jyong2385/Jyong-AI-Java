# 大模型结构化输出设计方案

## 1. 目标

扩展现有 Java 8 AI 客户端，让调用方通过参数明确选择普通文本或类型安全的 JSON 返回结果。JSON 模式由调用方传入目标 Java 类，框架负责生成 JSON Schema、约束模型输出、严格解析和校验结果，并在模型返回错误结构时进行有限重试。

本项目同时作为后续技术学习和方案参考项目。可复用能力必须放在 `src/main`，`src/test` 只保存测试代码、测试数据和测试替身。关键设计和不直观的控制流程使用简洁中文注释说明。

## 2. 对外接口

保留现有文本接口，确保向后兼容：

```java
ChatResponse chat(String message);
```

新增泛型 JSON 接口：

```java
<T> StructuredChatResponse<T> chat(String message, Class<T> responseType);
```

JSON 模式必须提供 `Class<T>`，用于：

1. 生成约束模型输出的 JSON Schema；
2. 将模型输出反序列化为确定的 Java 类型；
3. 在返回结果前执行严格 Jackson 校验和 Bean Validation。

同时提供位于主代码中的独立 Schema 工具：

```java
JsonNode JsonSchemaGenerator.generate(Class<?> responseType);
```

## 3. 整体架构

结构化输出编排与 HTTP 传输分离：

- `AiChatService` 是调用方入口，提供文本和泛型 JSON 两类操作；
- `OpenAiCompatibleChatService` 负责 HTTP 传输，JSON 模式下附加 OpenAI-compatible 的 `response_format`；
- `StructuredOutputService` 负责 Schema 生成、提示词约束、严格解析、Bean Validation 和有限重试；
- `JsonSchemaGenerator` 将 Jackson 可见的 JavaBean 属性转换成 JSON Schema；
- `StructuredOutputValidator` 负责严格反序列化和对象约束校验；
- `StructuredChatResponse<T>` 返回类型化数据、供应商、模型和实际尝试次数。

以上通用组件全部放在 `src/main/java`，便于业务复用和独立学习。

## 4. 返回模式与供应商兼容

内部请求使用明确的返回模式：

```java
public enum AiResponseType {
    TEXT,
    JSON
}
```

文本模式不生成 Schema，不解析 JSON，也不会因为格式问题重试。

不同 OpenAI-compatible 服务支持的结构化输出协议并不完全一致，因此通过配置选择传输模式：

- `json-schema`：发送 `{type: "json_schema", json_schema: {name, strict, schema}}`；
- `json-object`：发送 `{type: "json_object"}`，同时把生成的 Schema 写入提示词；
- `prompt-only`：不发送 `response_format`，只通过提示词和本地严格校验兜底。

默认使用兼容性较高的 `json-object`。无论供应商支持何种模式，本地严格校验始终是最终可信边界。

## 5. JSON Schema 生成

`JsonSchemaGenerator` 使用 Jackson 属性内省，使 Schema 字段名和实际序列化字段保持一致。首版支持：

- 字符串、布尔值、整数和小数；
- 枚举；
- 数组和 Java 集合；
- 嵌套 JavaBean；
- 字符串键 Map；
- 根据 `@NotNull`、`@NotBlank` 和 `@NotEmpty` 生成必填约束；
- 在适用场景下根据 `@Size` 生成长度约束。

递归对象通过定义和引用表达，避免无限展开。例如 `SectionNode.children` 会引用已注册的节点定义。无法安全表达的 Java 类型必须在调用模型前失败。

## 6. 入参控制

JSON 调用前必须完成以下检查：

1. `message` 非空且符合已有长度限制；
2. `responseType` 非空，并且是具体、可反序列化的类型；
3. 在发起模型请求前成功生成 Schema；
4. 最大尝试次数由配置控制，范围为 1—5，默认 3 次；
5. 约束提示词明确要求只返回一个完整 JSON，禁止 Markdown 代码围栏和解释文字，并包含目标 Schema。

调用参数或类型不合法时立即失败，不消耗模型请求。

## 7. 返回结果校验

每次 JSON 返回按以下顺序处理：

1. 拒绝空响应；
2. 只允许解析一个 JSON 值，尾部存在非空白内容即判定失败；
3. JavaBean 类型必须对应 JSON 对象；
4. 强制开启 `FAIL_ON_UNKNOWN_PROPERTIES`，不受全局 ObjectMapper 配置影响；
5. 对结果执行 Bean Validation，并递归校验 `@Valid` 字段；
6. 全部通过后才允许返回给调用方。

系统不会通过删除代码围栏、猜测缺失括号、强制类型转换或丢弃未知字段来静默修复 JSON，避免返回语义已经变化的数据。

业务不变量仍由业务服务负责。例如文档摘要的树结构、节点顺序和叶子摘要不变规则继续由 `DocumentSummaryValidator` 校验。

## 8. 重试机制

只有模型内容不是合法 JSON，或没有通过通用结构校验时，才触发 JSON 格式重试。网络故障、鉴权失败、供应商 HTTP 错误和调用参数错误不属于格式重试范围。

默认最多尝试 3 次。重试请求包含：

- 原始用户任务；
- 相同的 JSON Schema；
- 简洁的错误分类，例如 JSON 不合法、存在未知字段、缺少必填值或字段类型错误；
- 要求重新生成完整 JSON 对象的指令。

重试提示不得包含 Java 堆栈、密钥、HTTP 请求头或内部配置。最终异常只暴露稳定错误码和尝试次数，不回传完整模型原文。

## 9. 异常模型

- `InvalidStructuredOutputRequestException`：消息、目标类型、Schema 或重试配置不合法；对外暴露时映射为 HTTP 400；
- `StructuredOutputException`：所有 JSON 尝试均失败；映射为 HTTP 502；
- 现有 `AiServiceException`：继续负责传输、鉴权、超时和供应商 HTTP 错误。

日志只允许记录有长度限制的诊断摘要，禁止记录 API 密钥或无限长度的模型响应。

## 10. 文档摘要功能迁移

`AiDocumentSummaryService` 改用类型化调用：

```java
StructuredChatResponse<DocumentSummaryResponse> response =
        aiChatService.chat(prompt, DocumentSummaryResponse.class);
```

业务服务不再自行执行通用 Jackson 解析，但仍运行 `DocumentSummaryValidator.validateResponse`，因为树身份、顺序和叶子摘要保持不变属于业务规则，不是通用 JSON Schema 规则。

## 11. 配置

新增配置：

```yaml
ai:
  structured-output:
    max-attempts: 3
    response-format: json-object
```

约束：

- `max-attempts` 范围为 1—5；
- `response-format` 只能是 `json-schema`、`json-object` 或 `prompt-only`；
- 配置文件不得包含可提交的密钥，`application-local.yml` 继续保持 Git 忽略。

## 12. 项目文档规范

- 有长期价值的设计方案保存在 `docs/superpowers/specs`；
- 可执行实施计划保存在 `docs/plans`，并记录任务状态和最终验证证据；
- 设计、方案、计划和目录说明优先使用中文；
- 新增 `docs/PROJECT_STRUCTURE.md` 作为项目导航，说明主要目录、关键文件、职责、调用关系和扩展入口；
- 新增、删除或改变关键文件职责时同步更新项目导航；
- README 面向项目使用者，项目导航面向代码阅读者，两者避免重复堆砌实现细节。

## 13. 测试要求

测试必须覆盖：

- 文本调用保持原行为，不进入 JSON 校验；
- Java 类能够生成确定性 Schema，包括嵌套和递归 DTO；
- 不支持的类型在模型调用前失败；
- 正确 JSON 第一次调用即可返回；
- 非法 JSON、尾随文本、未知字段、错误类型、缺少必填值和 Bean Validation 失败触发重试；
- 后续尝试返回正确结果时成功，并记录真实尝试次数；
- 连续三次失败后产生安全的终止异常；
- 上游和网络错误不会被当作 JSON 格式错误重试；
- 文档摘要改用类型化接口后仍执行领域结构校验；
- 编译产物保持 Java 8 字节码 major version 52；
- 本地密钥不被 Git 跟踪，也不进入构建产物。

## 14. 非目标

- 流式结构化输出；
- 自动修正语义错误的合法对象；
- 通过公开 HTTP API 传入任意 Java 类名；
- 无限重试；
- 供应商专用的工具或函数调用；
- 完整实现 JSON Schema 草案的所有关键字。
