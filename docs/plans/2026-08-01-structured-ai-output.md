# 大模型结构化输出实施计划

> **执行要求：** 按任务顺序使用测试驱动开发实施；每完成一项及时勾选，并在最终验证后填写“完成记录”。

**目标：** 在兼容现有文本调用的前提下，增加由 Java 返回类型驱动的 JSON Schema、严格解析校验和有限纠错重试能力。

**架构：** `AiChatService` 对外提供文本和泛型 JSON 接口；OpenAI-compatible 实现负责传输与重试编排，Schema 生成器和结构校验器作为 `src/main` 下的独立通用组件。文档摘要业务迁移到泛型接口，但继续保留领域树结构校验。

**技术栈：** Java 8、Spring Boot 2.7.18、Jackson、Bean Validation、Spring RestTemplate、JUnit 5、AssertJ、MockRestServiceServer

## 全局约束

- 所有生产源码保持 Java 8 兼容，不使用 record、sealed class 或 Java 8 之后新增的 API。
- 现有 `ChatResponse chat(String message)` 的文本行为保持兼容。
- JSON 模式由调用方传入 `Class<T>`，不得通过公开 HTTP 参数加载任意类名。
- JSON Schema 生成、输出验证、重试和异常类型必须放在 `src/main`。
- `src/test` 只保存测试代码、夹具和测试替身。
- 关键公共接口、Schema 递归、严格解析和重试分支添加简洁中文注释。
- JSON 模式默认最多尝试 3 次，配置范围为 1—5 次。
- 只对模型内容格式或结构错误重试；网络、鉴权、超时和上游 HTTP 错误不重试。
- 不静默修复模型 JSON，不删除围栏、不补括号、不丢弃未知字段。
- 最终错误不得泄漏完整模型输出、密钥、请求头或堆栈。
- 不修改或覆盖用户当前对三份文档摘要测试 JSON 的未提交改动。
- 所有设计、计划、项目导航和完成记录优先使用中文。

---

### 任务 1：结构化输出公共模型与配置

**文件：**

- 创建：`src/main/java/com/jyong/ai/structured/model/AiResponseType.java`
- 创建：`src/main/java/com/jyong/ai/structured/model/StructuredResponseFormat.java`
- 创建：`src/main/java/com/jyong/ai/structured/model/StructuredChatResponse.java`
- 创建：`src/main/java/com/jyong/ai/structured/exception/InvalidStructuredOutputRequestException.java`
- 创建：`src/main/java/com/jyong/ai/structured/exception/StructuredOutputException.java`
- 修改：`src/main/java/com/jyong/ai/config/AiProperties.java`
- 修改：`src/main/resources/application.yml`
- 测试：`src/test/java/com/jyong/ai/config/AiPropertiesTests.java`
- 测试：`src/test/java/com/jyong/ai/structured/model/StructuredOutputModelTests.java`

**产出接口：**

```java
public enum AiResponseType { TEXT, JSON }

public enum StructuredResponseFormat {
    JSON_SCHEMA, JSON_OBJECT, PROMPT_ONLY
}

public final class StructuredChatResponse<T> {
    T getData();
    String getProvider();
    String getModel();
    int getAttempts();
}
```

- [x] 编写失败测试，验证默认最大尝试次数为 3、允许范围为 1—5、默认传输格式为 `JSON_OBJECT`，以及 `StructuredChatResponse<T>` 保存类型化数据和实际尝试次数。
- [x] 运行 `./mvnw -Dtest=AiPropertiesTests,StructuredOutputModelTests test`，确认因类型或配置不存在而失败。
- [x] 实现枚举、泛型响应和稳定异常类型；在公共类型上添加说明职责的中文 Javadoc。
- [x] 在 `AiProperties` 新增 `StructuredOutput` 配置组，并使用 Bean Validation 约束 `maxAttempts`。
- [x] 在 `application.yml` 增加不包含密钥的默认配置。
- [x] 运行聚焦测试和完整测试，确认通过。
- [x] 提交：`feat: add structured output models and configuration`。

### 任务 2：可复用 Java 类转 JSON Schema 工具

**文件：**

- 创建：`src/main/java/com/jyong/ai/structured/schema/JsonSchemaGenerator.java`
- 创建：`src/main/java/com/jyong/ai/structured/schema/JsonSchemaGenerationException.java`
- 创建：`src/test/java/com/jyong/ai/structured/schema/JsonSchemaGeneratorTests.java`
- 创建：`src/test/java/com/jyong/ai/structured/schema/fixture/SchemaRoot.java`
- 创建：`src/test/java/com/jyong/ai/structured/schema/fixture/SchemaChild.java`

**产出接口：**

```java
public JsonNode generate(Class<?> responseType);
```

**实现规则：**

- 使用 Jackson `ObjectMapper` 的序列化/反序列化属性内省确定 JSON 字段名；
- 对象属性默认加入 `required`，确保“类的完整结构”不会因 Java 默认 `null` 而被误判通过；
- 支持字符串、布尔、数字、枚举、数组、集合、字符串键 Map 和嵌套 Bean；
- Bean 定义只生成一次，通过 `$defs` 和 `$ref` 支持递归树；
- 根据 `@Size` 生成 `minLength/maxLength` 或 `minItems/maxItems`；
- 每个对象定义设置 `additionalProperties: false`；
- 原始 `Object`、接口、抽象类、通配泛型或无法确定元素类型的集合必须在模型调用前失败。

- [x] 编写失败测试，覆盖基本字段、枚举、集合、嵌套对象、递归 `children`、required、`additionalProperties: false`、`@Size` 和不支持类型。
- [x] 运行 `./mvnw -Dtest=JsonSchemaGeneratorTests test`，确认因生成器不存在而失败。
- [x] 实现确定性 Schema 生成；在类型分派、定义缓存和递归引用处加入中文注释。
- [x] 确保同一类型多次生成结果完全一致，且工具类不依赖测试夹具或业务模块。
- [x] 运行聚焦测试和完整测试，确认通过。
- [x] 提交：`feat: generate JSON Schema from Java types`。

### 任务 3：严格 JSON 解析与结构校验

**文件：**

- 创建：`src/main/java/com/jyong/ai/structured/validation/StructuredOutputValidator.java`
- 创建：`src/main/java/com/jyong/ai/structured/validation/StructuredOutputValidationException.java`
- 创建：`src/main/java/com/jyong/ai/structured/validation/StructuredOutputErrorType.java`
- 测试：`src/test/java/com/jyong/ai/structured/validation/StructuredOutputValidatorTests.java`

**产出接口：**

```java
public <T> T parseAndValidate(String content, Class<T> responseType, JsonNode schema);
```

**校验顺序：**

1. 内容非空；
2. Jackson 只解析一个完整 JSON 值，拒绝尾随文本；
3. 按生成的 Schema 递归检查必填字段、JSON 类型、枚举、长度、数组元素和额外字段；
4. 使用强制开启 `FAIL_ON_UNKNOWN_PROPERTIES` 的独立 `ObjectReader` 反序列化；
5. 使用 `javax.validation.Validator` 校验对象和嵌套 `@Valid` 字段。

- [x] 编写失败测试，覆盖合法对象、空内容、Markdown 围栏、截断 JSON、尾随解释、未知字段、缺少字段、错误类型、非法枚举、集合元素错误和 Bean Validation 失败。
- [x] 每个失败测试断言稳定错误分类，不断言或暴露完整模型原文。
- [x] 运行 `./mvnw -Dtest=StructuredOutputValidatorTests test`，确认因校验器不存在而失败。
- [x] 实现严格解析和递归 Schema 校验；为“不做静默修复”的边界添加中文注释。
- [x] 运行聚焦测试和完整测试，确认通过。
- [x] 提交：`feat: validate structured AI responses`。

### 任务 4：文本/JSON 参数化调用与有限重试

**文件：**

- 修改：`src/main/java/com/jyong/ai/service/AiChatService.java`
- 修改：`src/main/java/com/jyong/ai/service/impl/OpenAiCompatibleChatService.java`
- 修改：`src/main/java/com/jyong/ai/service/impl/MockAiChatService.java`
- 创建：`src/main/java/com/jyong/ai/structured/prompt/StructuredOutputPromptBuilder.java`
- 修改：`src/test/java/com/jyong/ai/service/impl/OpenAiCompatibleChatServiceTests.java`
- 修改：`src/test/java/com/jyong/ai/service/impl/MockAiChatServiceTests.java`
- 创建：`src/test/java/com/jyong/ai/structured/prompt/StructuredOutputPromptBuilderTests.java`

**产出接口：**

```java
ChatResponse chat(String message);

<T> StructuredChatResponse<T> chat(String message, Class<T> responseType);
```

**重试算法：**

```text
先校验入参并生成一次 Schema
for attempt = 1..maxAttempts:
  第一次发送原任务 + JSON 约束 + Schema
  后续发送原任务 + 相同 Schema + 上一次错误分类 + 重新完整生成指令
  调用模型一次
  严格解析和校验
  成功则返回数据和 attempt
全部失败则抛 StructuredOutputException
```

- [x] 编写失败测试，验证文本调用请求体不含 `response_format`，并且不会进入结构校验或格式重试。
- [x] 编写失败测试，验证三种配置分别生成 `json_schema`、`json_object` 或无 `response_format` 的请求体。
- [x] 编写失败测试，验证第一次成功、失败后成功、连续三次失败、每次使用同一 Schema、重试提示包含安全错误分类且不含堆栈。
- [x] 编写失败测试，验证 401/403、其他 HTTP 错误、超时和连接错误不进入 JSON 格式重试。
- [x] 运行聚焦测试，确认因泛型接口和编排逻辑缺失而失败。
- [x] 实现 `StructuredOutputPromptBuilder`，将首次约束和重试约束集中管理。
- [x] 扩展 OpenAI-compatible 请求模型的 `response_format`；在供应商兼容分支处添加中文注释。
- [x] 实现泛型调用和最大 1—5 次格式重试；Schema 只生成一次，上游错误立即退出。
- [x] 为 Mock 实现提供确定且不访问网络的结构化行为，避免默认开发环境因新增接口无法启动。
- [x] 运行聚焦测试和完整测试，确认通过。
- [x] 提交：`feat: add retried structured AI calls`。

### 任务 5：文档摘要迁移与安全错误映射

**文件：**

- 修改：`src/main/java/com/jyong/ai/document/service/AiDocumentSummaryService.java`
- 修改：`src/main/java/com/jyong/ai/exception/GlobalExceptionHandler.java`
- 修改：`src/test/java/com/jyong/ai/document/service/AiDocumentSummaryServiceTests.java`
- 修改：`src/test/java/com/jyong/ai/document/controller/DocumentSummaryControllerTests.java`

**迁移目标：**

```java
StructuredChatResponse<DocumentSummaryResponse> structured =
        aiChatService.chat(prompt, DocumentSummaryResponse.class);
validator.validateResponse(request, structured.getData());
```

- [x] 更新测试替身，使其按泛型接口返回模型响应序列，并验证摘要服务不再自行调用 ObjectMapper 解析。
- [x] 编写失败测试，验证通用 JSON 格式错误由结构化层重试，最终成功后仍执行文档树领域校验。
- [x] 编写失败测试，验证重试耗尽映射为 502 和稳定公开错误码，响应中不包含模型原文或内部异常。
- [x] 迁移摘要服务，删除重复通用解析逻辑，保留领域树校验。
- [x] 更新全局异常映射，不改变已有上游错误协议。
- [x] 运行文档摘要聚焦测试和完整测试，确认通过。
- [x] 提交：`refactor: use typed output for document summaries`。

### 任务 6：中文文档、项目导航与最终验证

**文件：**

- 创建：`docs/PROJECT_STRUCTURE.md`
- 修改：`README.md`
- 修改：`docs/plans/2026-08-01-structured-ai-output.md`

**项目导航内容：**

- 根目录构建文件、配置文件及本地密钥文件的职责；
- `src/main/java` 各业务包和通用结构化输出包的职责；
- `src/main/resources` 中配置和提示词目录的职责；
- `src/test/java` 与 `src/test/resources` 的边界；
- `docs/superpowers/specs`、`docs/plans` 和关键文档的用途；
- 文本调用、JSON 调用和文档摘要调用关系；
- 新增模型供应商、结构化 DTO 或业务校验器时的推荐扩展点。

- [x] 用中文更新 README，增加文本模式、JSON 泛型模式、Schema 工具、配置项和重试边界示例，不包含真实密钥。
- [x] 创建中文 `docs/PROJECT_STRUCTURE.md`，解释主要目录和关键文件职责，并链接设计与计划文档。
- [x] 运行 `./mvnw clean test`，记录测试总数以及失败、错误、跳过数。
- [x] 运行 `javap -verbose target/classes/com/jyong/ai/JyongAiApplication.class`，确认 major version 52。
- [x] 运行 `git diff --check`，确认没有空白错误。
- [x] 确认 `application-local.yml` 仍被忽略且未进入 `target`。
- [x] 扫描暂存差异、Git 跟踪文件和构建产物，确认不存在密钥模式。
- [x] 独立代码审查，修复全部 Critical 和 Important 问题并重新验证。
- [x] 更新本计划所有复选框和“完成记录”。
- [x] 提交：`docs: document structured output workflow`。

## 完成记录

已于 2026-08-01 在 `codex/init-spring-boot-ai` 分支完成。

- 新增文本/泛型 JSON 参数化调用、Java 类转 JSON Schema、严格结构校验和默认三次有限重试。
- 支持 `json-schema`、`json-object` 和 `prompt-only` 三种 OpenAI-compatible 结构约束方式。
- 文档摘要已迁移到泛型 JSON 调用，并继续执行树结构、顺序和叶子摘要领域校验。
- `./mvnw clean test`：BUILD SUCCESS；58 tests，0 failures，0 errors，0 skipped。
- `javap -verbose target/classes/com/jyong/ai/JyongAiApplication.class`：major version 52，保持 Java 8 字节码。
- `git diff --check` 无输出；Git 跟踪文件和 `target` 中未发现密钥模式。
- `application-local.yml` 继续被 `.gitignore` 忽略，且未进入构建产物。
- 独立审查发现的消息长度、Schema 定义碰撞、DTO 反序列化预检和枚举序列化问题均已修复；最终复审无 Critical 或 Important。
- 主要提交：`228aa0f`、`dffb6d0`、`d018f54`、`5e1dd9a`、`5f962dd`、`61ff9c7`、`dc53bf8`。
