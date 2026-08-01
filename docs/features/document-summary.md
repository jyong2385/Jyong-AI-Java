# 文档大纲摘要

## 接口与用途

在 `ai.provider=openai-compatible` 模式下，`POST /api/ai/document-summary` 根据完整大纲树、节点正文切片和叶子节点已有摘要，生成必填的全文摘要，并尽力补充非叶子节点摘要。当前版本每次请求将整份输入发送给模型，适用于能够放入模型上下文窗口的文档；不包含超长文档拆批、异步任务、持久化或流式输出。

请求包含 `sectionTree` 与 `sectionNodeContents`。树节点使用 `sectionNodeId`、`title`、`summary` 和 `children`；正文切片以节点 ID 关联。响应为：

```json
{
  "docSummary": "整篇文档摘要",
  "sectionTree": []
}
```

默认 Mock 模式会反射创建空的模型 DTO，随后服务端仍会合并原始树，因此可能返回 `docSummary: null`。该模式只用于接口连通和类型调用演示，不执行 Schema、通用结构校验或重试，不能用于验证文档摘要功能。

## 输入要求

- `sectionTree` 必填，至少含一个根节点；每个节点 ID、标题和 `children` 必须有效。
- 全树的 `sectionNodeId` 必须唯一。
- `sectionNodeContents` 必填；同一节点最多有一组切片，且每个引用必须指向树中已有节点。
- 叶子节点必须已有非空 `summary`；非叶子节点可以没有摘要。

不符合上述 HTTP 或业务语义约束的请求返回 HTTP 400 与 `INVALID_REQUEST`。

## 生成与模型协议

在 OpenAI-compatible 模式下，服务先校验请求，再将请求 JSON 填入摘要提示词模板，并通过结构化输出能力调用模型。提示词要求模型仅依据标题、正文切片和叶子节点已有摘要自底向上归纳；不得编造输入之外的事实，也不得生成或改写叶子摘要。

模型只返回扁平协议，而不返回树：

```json
{
  "docSummary": "必填的整篇文档摘要",
  "sectionSummaries": [
    {
      "sectionNodeId": "非叶子节点 ID",
      "summary": "节点摘要"
    }
  ]
}
```

在 OpenAI-compatible 模式下，`docSummary` 必须非空且不超过 300 个 Unicode code point。`sectionSummaries` 必须存在但可以为空数组；模型可以只生成部分非叶子节点。结构化输出层会对 JSON、必填字段、未知字段、类型和 `docSummary` 等通用约束执行校验，并在格式失败时按其配置重试。

## 部分结果合并与容错边界

服务端以原始 `sectionTree` 为唯一可信结构，先深拷贝该树，再按 `sectionNodeId` 合并模型摘要。标题、节点顺序、层级和叶子摘要均保留原值，模型不能决定这些内容。

- 仅非叶子节点可接受模型生成的摘要。
- 节点摘要可部分缺失或全部缺失；未命中的非叶子节点保留输入摘要（可能为空）。
- 未知 ID、叶子 ID、空 ID、空摘要和超过 200 个 Unicode code point 的摘要会被忽略。
- 同一节点出现多个合法摘要时，最后一个合法值生效；后续非法值不会清除已收集的结果。

在 OpenAI-compatible 模式下，若模型内容无法通过结构化输出通用校验并耗尽尝试次数，接口返回 HTTP 502 与 `AI_INVALID_STRUCTURED_OUTPUT`，且不泄露模型原文。上游鉴权、网络、超时和 HTTP 错误沿用统一上游错误处理，不会作为格式错误重试。

## 相关资源

- [文档摘要生成设计](../designs/2026-08-01-document-summary-generation-design.md)
- [部分结果合并设计](../designs/2026-08-01-document-summary-partial-merge-design.md)
- [正式提示词模板](../../src/main/resources/prompts/document-summary/document-summary-prompt.txt)
- [项目结构导航](../PROJECT_STRUCTURE.md)
