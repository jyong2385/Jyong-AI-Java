# 文档摘要部分结果合并设计方案

## 1. 目标

调整文档摘要生成逻辑：不再要求模型返回完整大纲树，也不再校验模型是否生成了每一个非叶子节点摘要。模型只返回全文摘要和已经生成的节点摘要列表，服务端按 `sectionNodeId` 将有效摘要合并回原始大纲树。

全文摘要 `docSummary` 代表整篇文档的摘要，必须存在且非空。节点摘要允许只生成一部分，也允许全部缺失。

## 2. 模型输出协议

新增仅供模型结构化输出使用的 DTO：

```json
{
  "docSummary": "整篇文档摘要",
  "sectionSummaries": [
    {
      "sectionNodeId": "chapter-1",
      "summary": "节点摘要"
    }
  ]
}
```

约束如下：

- `docSummary` 必须非空，长度不超过 300 个 Unicode code point；
- `sectionSummaries` 必须存在，但允许为空数组；
- 数组可以只包含部分节点；
- 每一项的 `sectionNodeId` 和 `summary` 必须非空；
- 单个节点摘要不超过 200 个 Unicode code point。

结构化输出通用层根据该 DTO 生成 JSON Schema。`docSummary` 缺失、为空或结构不合法时触发格式重试；达到尝试上限后返回安全的 502 错误。

## 3. 合并算法

服务端以原始请求的 `sectionTree` 为唯一可信树结构：

1. 深拷贝原始大纲树，保留节点数量、标题、顺序、层级和原摘要；
2. 遍历模型返回的 `sectionSummaries`，建立 `sectionNodeId -> 最后一个有效摘要` 映射；
3. 忽略未知节点 ID；
4. 忽略空 ID、空摘要和超过长度限制的摘要，避免单个无效节点导致整个文档失败；
5. 仅对非叶子节点应用模型摘要；
6. 叶子节点已有摘要始终保持原值；
7. 非叶子节点没有匹配摘要时保留输入原值；输入原值为空时继续为空，不报错；
8. 重复 ID 使用最后一个非空且合法的摘要，行为保持确定；
9. 最终返回模型的非空 `docSummary` 和合并后的原始树副本。

模型返回的节点标题、children 或完整树不再属于输出协议，也不会参与最终结果。

## 4. 组件职责

- `DocumentSummaryModelResponse`：描述模型必须返回的全文摘要和可选节点摘要列表；
- `GeneratedSectionSummary`：描述单个 `sectionNodeId` 和摘要；
- `DocumentSummaryMerger`：放在 `src/main`，负责深拷贝原始树和按 ID 宽松合并；
- `AiDocumentSummaryService`：校验输入、构造提示词、调用泛型 JSON 接口、调用合并器并返回现有 `DocumentSummaryResponse`；
- `DocumentSummaryValidator`：继续负责请求语义校验；不再对模型输出执行完整树和所有非叶子摘要校验。

合并能力是生产逻辑和可复用参考代码，必须放在 `src/main`，测试目录只保存测试与夹具。关键合并分支添加中文注释。

## 5. 提示词调整

文档摘要提示词改为要求模型：

- 生成必填的 `docSummary`；
- 尽力生成能够可靠归纳的非叶子节点摘要；
- 允许省略缺少有效内容或无法可靠归纳的节点；
- 只输出扁平 `sectionSummaries`，不返回完整树和正文切片；
- 不生成叶子节点摘要；
- 不得虚构输入之外的信息；
- 不确定节点是否能可靠归纳时省略该节点，而不是输出猜测内容。

## 6. 兼容性与错误边界

对外 REST 响应仍是：

```json
{
  "docSummary": "整篇文档摘要",
  "sectionTree": []
}
```

因此现有接口调用方无需修改响应结构。

以下情况正常返回：

- `sectionSummaries` 是空数组；
- 只生成部分节点摘要；
- 包含未知节点 ID；
- 包含叶子节点 ID；
- 同一节点出现多次；
- 某些非叶子节点摘要仍为空。

以下情况触发结构化输出重试：

- 输出不是合法 JSON；
- 缺少 `docSummary`；
- `docSummary` 为空或超过 300 个 code point；
- 缺少 `sectionSummaries` 或其类型不是数组；
- JSON 包含协议之外的未知字段。

节点列表中的单项错误采用宽松忽略策略，不应导致整个文档失败。为实现这一点，节点项的长度和非空判断由合并器执行，而不是用 Bean Validation 让整个结构化响应失败。

## 7. 测试要求

必须覆盖：

- 完整节点摘要能够按 ID 合并；
- 只生成部分节点摘要时正常返回；
- 空节点摘要列表时正常返回；
- 未知 ID 和叶子 ID 被忽略；
- 空摘要、超长摘要和空 ID 被忽略；
- 重复 ID 使用最后一个合法摘要；
- 未生成的非叶子节点保留输入原值或空值；
- 原始树的标题、顺序、层级和叶子摘要保持不变；
- `docSummary` 缺失、为空或超长时由结构化层重试并最终失败；
- 对外响应 Schema 保持不变；
- Java 8 字节码、密钥隔离和完整测试继续通过。

## 8. 文档维护

同步更新：

- `src/main/resources/prompts/document-summary/document-summary-prompt.txt`；
- `src/test/resources/test-data/document-summary/` 下的测试数据；
- `README.md`；
- `docs/PROJECT_STRUCTURE.md`；
- 对应中文实施计划和完成记录。
