# AI 协作开发治理实施计划

> **执行要求：** 在当前会话逐项执行，每完成一项及时勾选；文档类变更执行链接、结构和内容检查，最终运行完整项目测试并填写完成记录。

**目标：** 建立可供 AI 和开发者长期读取的项目协作规范，统一分支、计划、提交、文档、代码注释、测试报告与目的性读取规则。

**架构：** 根目录 `AGENTS.md` 提供机器优先读取的强制规则，`docs/standards` 提供详细解释，`docs/PROJECT_STRUCTURE.md` 提供导航。设计、功能说明、计划、测试报告和模板按职责归档，README 只保留项目级概览。

**技术栈：** Markdown、Git、Java 8、Spring Boot 2.7.18、Maven Wrapper

## 全局约束

- 当前稳定分支统一为 `main`，开发分支使用 `ai_dev_YYYYMMDD[_主题]`。
- 开发分支可以保存进行中工作，只有完成验证的代码才能合并到 `main`。
- 所有新增规范和说明优先使用中文。
- 不提交 `.codex/`、`application-local.yml` 或任何真实密钥。
- 不修改与本次治理规则无关的业务代码。
- 同一需求的小改动、审查修复和验证记录合并到本计划。

---

### Task 1：建立项目级强制规则和详细开发规范

**文件：**

- 创建：`AGENTS.md`
- 创建：`docs/standards/AI_DEVELOPMENT_GUIDE.md`
- 创建：`docs/templates/TEST_REPORT_TEMPLATE.md`

- [x] 创建精简的 `AGENTS.md`，明确任务前计划、分支命名、提交集成、测试、生产代码位置、注释、文档归类和目的性读取规则。
- [x] 创建详细中文开发规范，解释一小时检查点、长时间停顿、远程失败、同日分支冲突、任务范围和 `main` 稳定性规则。
- [x] 创建中文测试报告模板，包含环境、范围、输入、期望输出、实际输出、命令、统计、限制和结论。
- [x] 检查根规则与详细规范不存在冲突、模糊措辞或无法执行的承诺。
- [x] 提交：`docs: add project AI development rules`。

### Task 2：整理现有项目文档分类

**文件：**

- 移动：`docs/superpowers/specs/*.md` -> `docs/designs/*.md`
- 创建：`docs/features/structured-output.md`
- 创建：`docs/features/document-summary.md`

- [x] 将现有三个长期技术设计迁移到 `docs/designs/`，不修改其技术内容（实际发现四份，已全部迁移）。
- [x] 从 README 和现有设计中整理结构化输出功能说明，形成独立功能文档。
- [x] 从 README、提示词和现有设计中整理文档摘要接口、输入输出、部分合并与容错边界，形成独立功能文档。
- [x] 使用 `rg` 检查旧 `docs/superpowers/specs` 路径引用并统一更新。
- [x] 提交：`docs: organize design and feature documentation`。

### Task 3：精简 README 并更新项目导航

**文件：**

- 修改：`README.md`
- 修改：`docs/PROJECT_STRUCTURE.md`

- [x] README 保留项目定位、技术栈、快速启动、主要接口概览、配置入口和分类文档链接。
- [x] 将详细实现规则改为指向对应功能或设计文档，避免 README 承载完整算法说明。
- [x] 更新 `docs/PROJECT_STRUCTURE.md`，列出 `AGENTS.md` 和所有文档分类的用途及关键入口。
- [x] 核对导航中列出的目录和文件真实存在。
- [x] 提交：`docs: clarify project documentation navigation`。

### Task 4：生成测试报告并完成验证

**文件：**

- 创建：`docs/testing/2026-08-01-ai-development-governance-test-report.md`
- 修改：`docs/plans/2026-08-01-ai-development-governance.md`
- 修改：`.gitignore`

- [x] 检查所有 Markdown 相对链接目标存在，不检查代码示例中的占位路径（20 个受 Git 管理的项目 Markdown 文件、27 个相对链接，0 个失效）。
- [x] 运行 `./mvnw clean test`，记录测试总数、失败、错误和跳过数（63 / 0 / 0 / 0）。
- [x] 运行 `javap -verbose target/classes/com/jyong/ai/JyongAiApplication.class`，确认 Java 字节码 major version 52。
- [x] 运行 `git diff --check`，确认没有空白错误。
- [x] 确认 `application-local.yml` 与 `.codex/` 未被 Git 跟踪，且本地配置未进入 `target`（`.codex/` 已由 `.gitignore` 忽略）。
- [x] 扫描 Git 跟踪文件、差异和构建产物，确认不存在疑似真实密钥。
- [x] 根据模板生成本次中文测试报告，记录上述验证证据和已知限制（见 [测试报告](../testing/2026-08-01-ai-development-governance-test-report.md)）。
- [x] 根据最终审查修复 README 的 `local` profile 启动说明，并将计划、分支和测试报告规则统一覆盖重要代码、配置、文档与治理任务。
- [x] 提交受测内容 `406794fb6cd36b0ffd1e32e7c1a5c40d7fed34f8` 后，重新执行完整 Maven、Java 8 字节码、Markdown 链接、基线差异、忽略规则和敏感信息扫描。
- [x] 独立审查全部变更，修复 Critical 和 Important 问题后重新验证。
- [x] 更新全部复选框和完成记录（独立审查项按主代理要求保留待复审）。
- [x] 提交：`docs: add governance verification report`（治理验证记录提交；独立审查待主代理复审）。
- [x] 提交：`docs: record final governance verification evidence`（仅更新本计划与测试报告；提交 SHA 由 Git 历史和最终交付记录确定）。

## 完成记录

受测内容提交为 `406794fb6cd36b0ffd1e32e7c1a5c40d7fed34f8`。已在该提交上重新完成验证：20 个受 Git 管理的项目 Markdown 文件中的 27 个相对链接均有效；JUnit 测试共 63 项通过、失败 0、错误 0、跳过 0；应用入口字节码 major version 为 52；`git diff --check 5896a0d..406794f` 无空白错误；`application-local.yml` 与 `.codex/` 均未被跟踪，且两者受忽略规则保护，`target` 不含本地配置；Git 跟踪文件、工作区差异和构建产物的常见疑似真实密钥扫描均为 0。紧随受测内容提交的证据提交 `adf211bf1844c7263392d3706074cd1172f05f70` 仅更新本计划与[测试报告](../testing/2026-08-01-ai-development-governance-test-report.md)。最终独立审查发现的 3 个 Important 和 1 个 Minor 均已修复；复审未发现新的 Critical 或 Important，整条分支可交付。
