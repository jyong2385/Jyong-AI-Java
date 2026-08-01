# 测试报告：AI 协作开发治理

## 1. 基本信息

- 日期：`2026-08-01`
- 分支：`ai_dev_20260801_project_rules`
- 受测内容提交 SHA：`406794fb6cd36b0ffd1e32e7c1a5c40d7fed34f8`（简称 `406794f`）
- 证据提交：紧随受测内容提交的 `docs: record final governance verification evidence`；该提交仅更新本报告与实施计划，不改变受测内容，其 SHA 以 Git 历史和最终交付记录为准。
- 报告人：`Codex（AI 治理验证）`
- 结论：`有条件通过`

## 2. 测试环境

| 项目 | 实际值 |
|---|---|
| 操作系统 | macOS 15.0 |
| JDK | OpenJDK 17.0.12 LTS |
| Maven / Maven Wrapper | Apache Maven 3.9.7 / Maven Wrapper |
| Spring Boot / 应用版本 | Spring Boot 2.7.18 / `0.0.1-SNAPSHOT` |
| 外部依赖与配置 | 未调用真实模型服务；测试使用本地测试替身与 Mock HTTP；未记录任何密钥。 |

## 3. 测试范围

- 本次变更：项目协作规则、文档分类与导航的 Markdown 文档、`.gitignore`，以及本验证报告。
- 覆盖的需求与风险：Markdown 相对链接有效性、完整 Maven 回归、Java 8 字节码、Git 空白错误、本地配置与 `.codex/` 跟踪状态、构建产物与敏感信息泄露。
- 未覆盖范围及原因：独立代码审查由主代理在全部任务汇总后执行；本任务不修改业务代码，未进行真实外部模型调用。

## 4. 用例与结果

| 编号 | 场景/输入 | 期望输出 | 实际输出 | 结果 |
|---|---|---|---|---|
| T-01 | 20 个受 Git 管理的项目 Markdown 文件，忽略代码块中的占位路径 | 所有相对链接目标存在 | 检查 27 个相对链接，0 个失效 | 通过 |
| T-02 | `./mvnw clean test` | 全部测试通过 | 63 项通过，失败 0、错误 0、跳过 0 | 通过 |
| T-03 | `JyongAiApplication.class` | Java 字节码 major version 为 52 | `major version: 52` | 通过 |
| T-04 | `git diff --check 5896a0d..406794f` | 从治理任务基线到受测内容提交无空白错误 | 退出码 0，无输出 | 通过 |
| T-05 | Git 索引、忽略规则与 `target` | 本地配置和 `.codex/` 未被跟踪且 `.codex/` 受忽略规则保护；构建产物不含本地配置 | 本地配置未跟踪断言退出码 0、跟踪数 0；`.codex/` 跟踪数 0 且 `git check-ignore -v .codex/` 命中 `.gitignore`；`target` 中本地配置数 0 | 通过 |
| T-06 | Git 跟踪文件、工作区差异与 `target` 的模式扫描 | 不存在疑似真实密钥 | 三个独立范围的匹配文件/差异数均为 0；扫描只输出文件名或计数，不输出内容 | 通过 |

## 5. 执行命令

| 命令 | 用途 | 结果摘要 |
|---|---|---|
| 下方 Markdown 链接检查脚本 | 验证受 Git 管理的项目 Markdown 链接，并跳过围栏代码块中的示例路径 | 20 个文件、27 个相对链接、0 个失效 |
| `./mvnw clean test` | 完整编译与回归测试 | 退出码 0，构建成功 |
| `javap -verbose target/classes/com/jyong/ai/JyongAiApplication.class` | 验证编译产物字节码级别 | major version 52（Java 8） |
| `git diff --check 5896a0d..406794f` | 检查治理任务基线到受测内容提交的空白错误 | 退出码 0，无输出 |
| 下方 Git 跟踪、忽略与 `target` 检查命令 | 核验本地配置与 `.codex/` 状态 | 跟踪数均为 0；两者均受忽略规则保护 |
| 下方三条 `rg --pcre2` 扫描命令 | 分别扫描 Git 跟踪文件、工作区差异和 `target` | 三个范围均为 0；未打印任何可能的密钥值 |

### 可直接执行的完整验证命令

以下命令在仓库根目录执行，并先确认当前提交为受测内容提交；敏感信息扫描只输出计数，且不会读取或输出 `.codex/` 内容。

```bash
test "$(git rev-parse HEAD)" = "406794fb6cd36b0ffd1e32e7c1a5c40d7fed34f8"

python3 - <<'PY'
from pathlib import Path
import re
import subprocess

root = Path.cwd()
files = subprocess.check_output(['git', 'ls-files', '*.md'], text=True).splitlines()
pattern = re.compile(r'!?\[[^\]]*\]\(([^)]+)\)')
errors, checked = [], 0
for relative in files:
    path, fenced = root / relative, False
    for number, line in enumerate(path.read_text(encoding='utf-8', errors='replace').splitlines(), 1):
        if re.match(r'^\s*(```|~~~)', line):
            fenced = not fenced
            continue
        if fenced:
            continue
        for raw in pattern.findall(line):
            target = raw.strip()
            target = target[1:target.index('>')] if target.startswith('<') and '>' in target else target.split(maxsplit=1)[0]
            target = target.split('#', 1)[0].split('?', 1)[0]
            if not target or target.startswith(('#', '/', 'http://', 'https://', 'mailto:', 'tel:')) or any(token in target for token in ('<', '>', '{', '}', '...')):
                continue
            checked += 1
            if not (path.parent / target).exists():
                errors.append(f'{relative}:{number} -> {target}')
print(f'MARKDOWN_LINK_FILES={len(files)}')
print(f'MARKDOWN_RELATIVE_LINKS_CHECKED={checked}')
print(f'MARKDOWN_BROKEN_LINKS={len(errors)}')
raise SystemExit(bool(errors))
PY

./mvnw clean test
javap -verbose target/classes/com/jyong/ai/JyongAiApplication.class | rg 'major version'
git diff --check 5896a0d..406794f
git check-ignore -v application-local.yml .codex/
test "$(git ls-files ':(glob)**/application-local.yml' | wc -l | tr -d ' ')" = "0"
test "$(git ls-files .codex | wc -l | tr -d ' ')" = "0"
test "$(find target -type f -name 'application-local.yml' -print | wc -l | tr -d ' ')" = "0"
printf 'application-local.yml tracked=%s\n' "$(git ls-files ':(glob)**/application-local.yml' | wc -l | tr -d ' ')"
printf '.codex tracked=%s\n' "$(git ls-files .codex | wc -l | tr -d ' ')"
printf 'target application-local.yml=%s\n' "$(find target -type f -name 'application-local.yml' -print | wc -l | tr -d ' ')"
```

敏感信息扫描的三个范围必须分开执行：

```bash
readonly SECRET_PATTERN='(?i)(sk-[a-z0-9_-]{20,}|gh[pousr]_[a-z0-9_]{20,}|github_pat_[a-z0-9_]{20,}|AIza[a-z0-9_-]{20,}|AKIA[0-9A-Z]{16}|-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----|(?:api[_-]?key|secret|token|password)\s*[:=]\s*\S{20,})'
TRACKED_SECRET_MATCH_FILES="$(git ls-files -z | xargs -0 rg -l -I --pcre2 "$SECRET_PATTERN" 2>/dev/null | wc -l | tr -d ' ')"
if git diff --no-ext-diff HEAD -- . | rg -q --pcre2 "$SECRET_PATTERN"; then WORKTREE_SECRET_DIFF_MATCH=1; else WORKTREE_SECRET_DIFF_MATCH=0; fi
TARGET_SECRET_MATCH_FILES="$(rg -l -I --pcre2 "$SECRET_PATTERN" target 2>/dev/null | wc -l | tr -d ' ')"
printf 'tracked=%s worktree_diff=%s target=%s\n' "$TRACKED_SECRET_MATCH_FILES" "$WORKTREE_SECRET_DIFF_MATCH" "$TARGET_SECRET_MATCH_FILES"
test "$TRACKED_SECRET_MATCH_FILES" = "0"
test "$WORKTREE_SECRET_DIFF_MATCH" = "0"
test "$TARGET_SECRET_MATCH_FILES" = "0"
```

## 6. 测试统计

| 类别 | 执行项 | 通过 | 失败 | 错误 | 跳过/未执行 |
|---|---:|---:|---:|---:|---:|
| 治理验证项 | 6 | 6 | 0 | 0 | 0 |
| JUnit 测试 | 63 | 63 | 0 | 0 | 0 |

## 7. 限制、风险与后续项

- 已知限制：敏感信息检查为常见真实密钥格式的静态模式扫描，不能替代密钥管理系统或人工安全审查。
- 风险与影响：`.codex/` 已由 `.gitignore` 忽略且未被跟踪；仍应避免把其中内容显式强制加入 Git。
- 后续项：主代理完成全部变更的独立审查；如发现 Critical 或 Important 问题，应修复后重新执行本报告中的相关验证。

## 8. 结论

受测内容提交 `406794fb6cd36b0ffd1e32e7c1a5c40d7fed34f8` 的 6/6 项治理验证均已通过：20 个受 Git 管理的项目 Markdown 文件中的 27 个相对链接有效，应用入口字节码为 Java 8（major version 52），且未发现空白错误、本地配置跟踪/构建泄露或常见疑似真实密钥。`./mvnw clean test` 在该提交上重新完整执行，JUnit 63/63 项通过。紧随其后的证据提交仅更新本报告与实施计划，不改变受测内容。由于独立审查尚待主代理对全部汇总变更执行，本次结论为有条件通过，尚不作为合并到 `main` 的最终依据。
