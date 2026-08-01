# 文档摘要部分结果合并实施计划

> **执行要求：** 按任务顺序使用测试驱动开发实施；每完成一项及时勾选，并在最终验证后填写“完成记录”。

**目标：** 让模型只返回必填全文摘要和可选节点摘要列表，服务端按节点 ID 将有效摘要宽松合并到原始大纲树，允许节点摘要部分或全部缺失。

**架构：** 新增模型专用响应 DTO 和独立 `DocumentSummaryMerger`。结构化输出通用层保证 `docSummary` 和 JSON 外层协议有效，合并器负责忽略无效节点项并以原始树作为最终结构来源。

**技术栈：** Java 8、Spring Boot 2.7.18、Jackson、Bean Validation、现有结构化输出模块、JUnit 5、AssertJ、MockMvc

## 全局约束

- `docSummary` 必须非空且不超过 300 个 Unicode code point。
- 节点摘要可以只生成部分，也可以全部不生成。
- 最终 `sectionTree` 必须从输入树深拷贝产生，不信任模型返回结构。
- 叶子节点摘要始终保持输入原值。
- 未知 ID、叶子 ID、空 ID、空摘要和超过 200 code point 的摘要均忽略，不报错。
- 重复节点 ID 使用最后一个合法摘要。
- 未匹配的非叶子节点保留输入原值，原值为空时继续为空。
- 对外 `DocumentSummaryResponse` 结构保持不变。
- 通用合并逻辑放在 `src/main`，测试目录只保存测试和夹具。
- 关键合并与容错分支添加中文注释。
- 保留并理解当前三份测试 JSON 的未提交修改，在其基础上调整，不直接覆盖或丢弃。

---

### 任务 1：模型专用响应 DTO 与宽松合并器

**文件：**

- 创建：`src/main/java/com/jyong/ai/document/model/DocumentSummaryModelResponse.java`
- 创建：`src/main/java/com/jyong/ai/document/model/GeneratedSectionSummary.java`
- 创建：`src/main/java/com/jyong/ai/document/service/DocumentSummaryMerger.java`
- 测试：`src/test/java/com/jyong/ai/document/service/DocumentSummaryMergerTests.java`

**产出接口：**

```java
public DocumentSummaryResponse merge(
        DocumentSummaryRequest request,
        DocumentSummaryModelResponse modelResponse);
```

- [x] 编写失败测试，验证完整摘要和部分摘要按 ID 合并，同时原始请求对象不被修改。
- [x] 编写失败测试，验证空列表正常返回，未生成节点保留原值或空值。
- [x] 编写失败测试，验证未知 ID、叶子 ID、空 ID、空摘要和超长摘要被忽略。
- [x] 编写失败测试，验证重复 ID 使用最后一个合法摘要，且后续无效值不会覆盖前一个合法值。
- [x] 运行 `./mvnw -Dtest=DocumentSummaryMergerTests test`，确认因 DTO 和合并器不存在而失败。
- [x] 实现 DTO：`docSummary` 使用 `@NotBlank` 和 `@Size(max=300)`；`sectionSummaries` 使用 `@NotNull`，列表项本身不加导致整体失败的内容约束。
- [x] 实现深拷贝和宽松合并器，在“叶子保护、未知 ID、非法摘要和重复 ID”分支添加中文注释。
- [x] 运行聚焦测试和完整测试，确认通过。
- [x] 提交：`feat: merge partial document summaries`。

### 任务 2：提示词改为扁平部分摘要协议

**文件：**

- 修改：`src/main/resources/prompts/document-summary/document-summary-prompt.txt`
- 修改：`src/test/java/com/jyong/ai/document/prompt/PromptTemplateLoaderTests.java`

**输出 Schema：**

```json
{
  "docSummary": "必填全文摘要",
  "sectionSummaries": [
    {
      "sectionNodeId": "非叶子节点ID",
      "summary": "节点摘要"
    }
  ]
}
```

- [x] 先修改提示词测试，要求包含全文摘要必填、节点可省略、只生成非叶子节点、扁平数组、未知事实禁止和纯 JSON 约束，并确保不再要求返回完整树。
- [x] 运行提示词测试，确认旧模板无法满足新断言。
- [x] 用中文重写模型输出与任务算法部分；明确无法可靠归纳时省略节点，不输出空摘要或猜测内容。
- [x] 保留唯一输入占位符和现有事实边界、长度与表达约束。
- [x] 运行聚焦测试和完整测试，确认通过。
- [x] 提交：`refactor: simplify document summary prompt output`。

### 任务 3：摘要服务迁移到部分结果合并

**文件：**

- 修改：`src/main/java/com/jyong/ai/document/service/AiDocumentSummaryService.java`
- 修改：`src/test/java/com/jyong/ai/document/service/AiDocumentSummaryServiceTests.java`
- 修改：`src/test/java/com/jyong/ai/document/controller/DocumentSummaryControllerTests.java`

**调用方式：**

```java
StructuredChatResponse<DocumentSummaryModelResponse> generated =
        aiChatService.chat(prompt, DocumentSummaryModelResponse.class);
return merger.merge(request, generated.getData());
```

- [x] 修改服务测试替身，使其返回模型专用 DTO，并验证传给泛型接口的类型是 `DocumentSummaryModelResponse.class`。
- [x] 编写失败测试，验证部分列表、空列表和未知节点仍正常返回 200。
- [x] 编写失败测试，验证 `docSummary` 为空时结构化层异常仍映射为安全 502。
- [x] 修改摘要服务构造器，注入 `DocumentSummaryMerger`，删除模型完整树领域校验调用。
- [x] 保留请求语义校验、输入 JSON 序列化和提示词加载。
- [x] 运行服务、控制器聚焦测试和完整测试，确认通过。
- [x] 提交：`refactor: accept partial document summary output`。

### 任务 4：测试数据、中文文档与最终验证

**文件：**

- 修改：`src/test/resources/test-data/document-summary/model-response.json`
- 修改：`src/test/resources/test-data/document-summary/expected-response.json`
- 按需修改：`src/test/resources/test-data/document-summary/request.json`
- 修改：`README.md`
- 修改：`docs/PROJECT_STRUCTURE.md`
- 修改：`docs/plans/2026-08-01-document-summary-partial-merge.md`

- [x] 检查当前三份未提交测试 JSON 的差异，保留其中新增的业务数据和层级。
- [x] 将模型响应夹具改为 `docSummary + sectionSummaries`，至少有一个非叶子节点故意缺失，以证明部分结果兼容。
- [x] 将期望响应夹具保持为 `docSummary + sectionTree`，验证缺失节点摘要仍为空或保留原值。
- [x] 更新 README 和项目结构导航，说明模型扁平输出、按 ID 合并、节点可缺失和全文摘要必填。
- [x] 运行 `./mvnw clean test`，记录测试总数以及失败、错误、跳过数。
- [x] 运行 `javap -verbose target/classes/com/jyong/ai/JyongAiApplication.class`，确认 major version 52。
- [x] 运行 `git diff --check`，确认没有空白错误。
- [x] 确认 `application-local.yml` 仍被忽略且未进入 `target`。
- [x] 扫描 Git 跟踪文件、差异和构建产物，确认不存在密钥模式。
- [x] 独立代码审查，修复全部 Critical 和 Important 问题后重新验证。
- [x] 更新计划复选框和“完成记录”。
- [x] 提交：`docs: document partial summary merge`。

## 完成记录

独立代码审查发现两个 Important 问题：节点坏项会被默认必填 Schema 提前拒绝，以及 `@Size` 会按 UTF-16 单元错误计算 emoji。现已新增通用的可选/可空 Schema 注解，以标准 `anyOf` 表达 JSON `null`；同时新增按 Unicode code point 计数的校验注解，并通过真实 Schema 生成与结构化校验链路覆盖缺字段、空项和 300/301 个 emoji 边界。

最终执行 `./mvnw clean test`：63 个测试，0 失败、0 错误、0 跳过，构建成功。主类字节码 `major version: 52`，符合 Java 8；`git diff --check` 无空白错误；`application-local.yml` 仍由 `.gitignore` 排除且未复制到 `target`；Git 跟踪文件、工作区差异和构建产物的密钥模式扫描均无发现。

独立审查最初无 Critical、2 个 Important；两个 Important 均已修复并完成回归。主要提交：`fecfe62`、`c5b3971`、`a917d36`、`8fa18be`，审查修复随最终提交保存。
