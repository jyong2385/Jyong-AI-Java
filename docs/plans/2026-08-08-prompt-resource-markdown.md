# 提示词资源 Markdown 化实施计划

**目标：** 将生产资源目录中的提示词模板统一改为 `.md` 文件，并保持文档摘要提示词加载行为不变。

**方案：** 仅重命名真实提示词资源，同步修改 classpath 加载路径和文档引用；SSE 与模型响应 `.txt` 测试夹具不属于提示词，不纳入变更。

**技术栈：** Java 8、Spring Boot 2.7、Maven、JUnit 5

## 约束

- 保留用户对 `AGENTS.md` 的未提交修改，不纳入本任务提交。
- 不修改提示词正文，不改变占位符替换和摘要生成逻辑。
- 不重命名 `src/test/resources/test-data/` 中的协议与响应夹具。

## 涉及文件

- 重命名：`src/main/resources/prompts/document-summary/document-summary-prompt.txt` → `document-summary-prompt.md`
- 修改：`src/main/java/com/jyong/ai/document/prompt/PromptTemplateLoader.java`
- 修改：`docs/features/document-summary.md`
- 修改：`docs/PROJECT_STRUCTURE.md`
- 验证：`src/test/java/com/jyong/ai/document/prompt/PromptTemplateLoaderTests.java`

## 实施步骤

- [x] 将文档摘要提示词资源扩展名改为 `.md`。
- [x] 更新 `PromptTemplateLoader` 中的 classpath 路径。
- [x] 更新功能文档和项目结构导航中的资源链接。
- [x] 搜索并确认生产代码与文档中不存在非测试、非迁移说明性质的旧 `.txt` 提示词引用。
- [x] 运行 `PromptTemplateLoaderTests` 专项测试。
- [x] 运行完整 Maven 测试并检查 Java 8 字节码兼容性。
- [x] 检查变更范围，提交开发分支。

## 验收标准

- 构建产物中包含 `prompts/document-summary/document-summary-prompt.md`。
- `PromptTemplateLoader` 能正常读取并渲染模板，输入 JSON 只替换一次。
- 旧提示词路径不再被生产代码或项目文档引用。
- 相关测试和完整回归测试通过。

## 完成记录

- 当前状态：实现、验证与开发分支提交完成。
- 专项测试：`./mvnw clean -q -Dtest=PromptTemplateLoaderTests test`，通过。
- 完整回归：`./mvnw -q test`，149 个测试，0 失败、0 错误、0 跳过。
- 构建产物：仅包含 `target/classes/prompts/document-summary/document-summary-prompt.md`。
- Java 兼容性：主类字节码 major version 52，兼容 Java 8。
