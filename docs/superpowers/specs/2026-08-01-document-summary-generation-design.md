# 文档大纲摘要生成设计

## 1. 目标

为现有 Spring Boot AI 项目增加文档摘要能力：接收完整大纲树和节点正文切片，调用一次 AI 模型生成全部非叶子节点摘要与全文摘要，并在返回客户端前验证模型没有改变树结构或叶子摘要。

第一阶段只处理一次请求内的完整文档，不实现超长文档拆批、异步任务、摘要持久化、流式输出或逐节点多次模型调用。

## 2. 核心方案

采用“单次模型调用 + 严格结果校验”：

```text
POST /api/ai/document-summary
        ↓
请求 Bean Validation
        ↓
DocumentSummaryService
  ├── 输入语义校验（ID 唯一、切片引用有效）
  ├── PromptTemplateLoader
  ├── Jackson 序列化输入
  ├── AiChatService.chat(prompt)（单次调用）
  ├── Jackson 解析模型 JSON
  └── 输出不变量校验
        ↓
DocumentSummaryResponse
```

单次调用降低费用与延迟，并保持与现有 `AiChatService` 的兼容。代码层校验负责阻止结构被模型篡改，不把模型输出直接视为可信数据。

## 3. API 与数据模型

新增 `POST /api/ai/document-summary`。

请求：

```json
{
  "sectionTree": [
    {
      "sectionNodeId": "1",
      "title": "总则",
      "summary": "",
      "children": []
    }
  ],
  "sectionNodeContents": [
    {
      "sectionNodeId": "1",
      "contents": ["正文切片"]
    }
  ]
}
```

响应：

```json
{
  "docSummary": "全文摘要",
  "sectionTree": []
}
```

Java 模型使用普通 JavaBean，兼容 Java 8：

- `DocumentSummaryRequest`：`sectionTree`、`sectionNodeContents`。
- `SectionNode`：`sectionNodeId`、`title`、`summary`、`children`。
- `SectionNodeContent`：`sectionNodeId`、`contents`。
- `DocumentSummaryResponse`：`docSummary`、`sectionTree`。

树节点模型供输入与输出复用。Service 在处理前对请求做深拷贝或只读比较，避免模型结果覆盖原输入后失去校验基准。

## 4. 输入校验

HTTP 层使用 Bean Validation 检查：

- `sectionTree` 必填且至少包含一个根节点。
- 节点 ID、标题必填，children 不得为 null。
- `sectionNodeContents` 不得为 null；contents 不得为 null，元素不得为 null。

Service 层检查树语义：

- 全树 `sectionNodeId` 唯一。
- `sectionNodeContents` 中同一 ID 最多出现一次。
- 切片引用的 ID 必须存在于大纲树。
- 叶子节点必须已有非空 summary；非叶子节点允许 summary 为空。

违反输入约束时返回 HTTP 400，错误码 `INVALID_REQUEST`。

## 5. 提示词设计

提示词保存为：

`src/main/resources/prompts/document-summary/document-summary-prompt.txt`

优化重点：

- 将不可变约束、处理算法、信息来源优先级、空内容规则和输出契约分区。
- 明确“直接子节点摘要”在模型自底向上处理中包含刚生成的非叶子摘要。
- 定义有效内容：去除空白后非空的切片或摘要。
- 明确根可能有多个，`docSummary` 仅从全部根节点最终摘要归纳。
- 明确叶子摘要逐字符保留，包含空格、标点时也不得规范化。
- 明确非叶子节点原有 summary 一律作为待生成字段，不作为事实来源。
- 要求先完成内部处理再只输出 JSON，禁止暴露推理过程。
- 使用单一占位符 `{{DOCUMENT_SUMMARY_INPUT_JSON}}`，由代码替换为 Jackson 序列化后的请求 JSON。

提示词模板由 classpath loader 以 UTF-8 加载；占位符缺失或资源不可读时视为服务器配置错误。

## 6. 模型输出校验

模型回复必须是纯 JSON。第一阶段不接受 Markdown 围栏或附加解释，以便及时暴露提示词或模型兼容问题。

解析后逐节点递归验证以下不变量：

- 根节点数量相同。
- 每个位置的 `sectionNodeId`、`title` 完全一致。
- 每个节点的 children 数量与顺序完全一致。
- 叶子节点 summary 与输入逐字符一致。
- 非叶子节点 summary 去除空白后非空且不超过 200 个 Unicode code point。
- `docSummary` 去除空白后非空且不超过 300 个 Unicode code point。
- 输出不得包含输入树以外的节点。

模型 JSON 无法解析或违反任一不变量时抛出 `DocumentSummaryGenerationException`，对外返回 HTTP 502、错误码 `AI_INVALID_SUMMARY_RESPONSE`，不返回模型原文或内部异常。

## 7. 组件边界

- `DocumentSummaryController`：HTTP 输入与返回。
- `DocumentSummaryService`：摘要用例接口。
- `AiDocumentSummaryService`：语义校验、提示词组装、单次模型调用、解析与结果验证。
- `PromptTemplateLoader`：只负责加载模板并替换输入占位符。
- `DocumentSummaryValidator`：只负责请求树语义和模型输出不变量。
- `DocumentSummaryGenerationException`：表示模型输出不可用。
- `GlobalExceptionHandler`：将输入语义错误映射为 400，将模型输出错误映射为 502。

各组件采用构造器注入。提示词内容不硬编码在 Java 类中。

## 8. 测试数据

创建独立目录：

`src/test/resources/test-data/document-summary/`

包含：

- `request.json`：多根、多层树，覆盖父节点自身切片、无自身切片、叶子既有摘要和空内容回退。
- `model-response.json`：满足全部约束的模型回复。
- `expected-response.json`：API 期望结果；初始阶段与模型回复相同，但独立保存以表达测试契约。

测试数据采用虚构的《研发资料管理办法》，避免真实敏感信息。

## 9. 测试策略

- Prompt 测试：模板可加载、占位符只替换一次、输入 JSON 原样嵌入、关键约束存在。
- Validator 测试：重复 ID、未知切片 ID、叶子摘要缺失、结构变化、叶子摘要变化、摘要为空或超长。
- Service 测试：只调用模型一次；使用测试夹具生成期望响应；非法 JSON 和不变量违规转换为业务异常。
- Controller 测试：成功响应、Bean Validation 400、语义校验 400、模型输出错误 502。
- 全量验证：`./mvnw clean test` 与 Java 8 字节码 major version 52 检查。

测试不调用真实 AI 服务，不读取本地密钥；摘要服务测试注入可控的 `AiChatService` 测试替身。

## 10. 目录规则与文档

- 提示词目录：`src/main/resources/prompts/document-summary/`。
- 测试数据目录：`src/test/resources/test-data/document-summary/`。
- 设计文档：`docs/superpowers/specs/`。
- 实施计划：`docs/plans/`。
- README 增加摘要 API、测试数据和本地 DeepSeek profile 的使用说明，但不包含密钥。

## 11. 完成标准

- API 能把合法请求组装成优化提示词并只调用一次 AI 服务。
- 合法模型 JSON 被解析并返回。
- 模型无法修改结构、标题、ID、顺序或叶子摘要。
- 摘要长度、空值和结构异常均被安全拒绝。
- 提示词与测试数据分别保存在独立目录。
- 自动化测试不访问真实模型且覆盖核心成功与失败路径。
- 本地密钥不在 Git 差异或构建产物中。
