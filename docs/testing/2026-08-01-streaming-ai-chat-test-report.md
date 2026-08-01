# 测试报告：通用流式 AI 聊天

## 1. 基本信息

- 日期：`2026-08-01`
- 分支：`ai_dev_20260801_streaming_chat`
- 受测内容提交 / Task 5 提交：`229b6107dbd7bf5924cc682143eed68d79560db5`（`docs: document streaming AI chat`）
- 记录修复说明：本轮只更正实施计划与本测试报告，不改变上述提交中的受测生产代码、配置、测试或夹具内容。
- 报告人：`Codex（Task 5 文档与验证）`
- 结论：`有条件通过`；自动化验证已通过，独立审查由主代理在全部任务汇总后执行。

## 2. 测试环境

| 项目 | 实际值 |
|---|---|
| 操作系统 | macOS 15.0（24A335，aarch64） |
| JDK | Oracle Java 17.0.12 LTS；Maven 编译目标保持 Java 8 |
| Maven / Maven Wrapper | Apache Maven 3.9.7 / Maven Wrapper |
| Spring Boot / 应用版本 | Spring Boot 2.7.18 / `0.0.1-SNAPSHOT` |
| 外部依赖与配置 | 未调用真实模型服务；测试使用本地 Mock、MockMvc、MockRestServiceServer 和内存输入流；未记录任何密钥。 |

## 3. 测试范围

- 本次变更：文本与结构化流式 Java API、OpenAI-compatible SSE 读取、结构化重试、取消与资源释放、文本 REST SSE、Mock 行为、配置、测试夹具和中文文档。
- 覆盖的需求与风险：正常 delta/完成，LF/CRLF 和跨块读取，空内容/提前 EOF/畸形或非 SSE 响应，上游鉴权/网络/空闲超时，结构化 token 分片/未知字段/Bean Validation/重试耗尽，取消竞争与阻塞读取关闭，执行器饱和及排队任务移除，非流式回归、Java 8 字节码、Markdown 链接、Git 忽略与敏感信息泄露。
- 未覆盖范围及原因：未连接真实 OpenAI-compatible 服务，无法复核具体供应商对 SSE、DNS resolver 和响应头超时的实现差异；独立审查由主代理执行，因此本报告不记录审查结论。

## 4. 用例与结果

| 编号 | 场景/输入 | 期望输出 | 实际输出 | 结果 |
|---|---|---|---|---|
| T-01 | `streaming-chat/openai-text-success.txt` 与 `expected-events.json` | attempt 1 依次产生 `你`、`好`，最终文本为 `你好` | 夹具引用完整；服务测试验证相同 delta 顺序、拼接结果和资源关闭 | 通过 |
| T-02 | 两个结构化尝试夹具；首次为非法 JSON，第二次为 `{"value":"fixed"}` | 第二次 `attempt-start` 重置首轮片段，只交付校验后的 `data.value=fixed`，`attempts=2` | 夹具引用完整；服务测试验证独立缓冲、重试提示脱敏和最终类型对象 | 通过 |
| T-03 | LF/CRLF、多 `data:` 行、注释、跨读取块、`[DONE]`、提前 EOF、畸形事件 | 正确分帧；完成、取消和异常路径关闭资源 | `OpenAiSseParserTests` 13 项通过 | 通过 |
| T-04 | 文本及结构化 OpenAI-compatible 正常、边界、失败与取消场景 | 安全单终态；结构化数据仅在完整校验后交付；非格式错误不重试 | `OpenAiCompatibleChatServiceTests` 61 项通过 | 通过 |
| T-05 | REST SSE 正常顺序、请求校验、客户端生命周期、发送失败、任务拒绝与排队取消 | 具名事件顺序正确，终止路径取消上游，错误不泄露内部信息 | `AiChatControllerTests` 18 项通过 | 通过 |
| T-06 | Mock 文本和结构化流 | 文本产生一个完整 delta；结构化流保持空 JavaBean 语义且不伪造 JSON 增量 | `MockAiChatServiceTests` 3 项通过 | 通过 |
| T-07 | `./mvnw clean test` | 所有流式及既有功能回归通过 | 148 项通过，失败 0、错误 0、跳过 0，`BUILD SUCCESS` | 通过 |
| T-08 | 项目 Markdown、字节码、Git 差异/忽略规则和三范围安全扫描 | 相对链接无失效；major version 52；无空白错误、本地配置泄露或疑似真实密钥 | 24 个 Markdown 文件的 41 个相对链接无失效；major 52；其他计数均为 0 | 通过 |

## 5. 执行命令

以下命令均在仓库根目录执行。Markdown 检查覆盖 Git 已跟踪和准备提交的 Markdown，并跳过代码围栏中的示例路径。敏感信息扫描严格只输出计数，不输出匹配内容。

```bash
python3 - <<'PY'
from pathlib import Path
import json

root = Path('src/test/resources/test-data/streaming-chat')
manifest = json.loads((root / 'expected-events.json').read_text(encoding='utf-8'))
references = [manifest['textSuccess']['upstreamSse']]
references.extend(item['upstreamSse'] for item in manifest['structuredRetry']['attempts'])
missing = [name for name in references if not (root / name).is_file()]
print(f'STREAM_FIXTURE_REFERENCES={len(references)}')
print(f'STREAM_FIXTURE_MISSING={len(missing)}')
raise SystemExit(bool(missing))
PY

./mvnw clean test

python3 - <<'PY'
from pathlib import Path
import xml.etree.ElementTree as ET

files = sorted(Path('target/surefire-reports').glob('TEST-*.xml'))
totals = {'tests': 0, 'failures': 0, 'errors': 0, 'skipped': 0}
for path in files:
    root = ET.parse(path).getroot()
    for key in totals:
        totals[key] += int(root.attrib.get(key, 0))
print(f'SUREFIRE_REPORT_FILES={len(files)}')
for key, value in totals.items():
    print(f'{key.upper()}={value}')
PY

javap -verbose target/classes/com/jyong/ai/JyongAiApplication.class | rg 'major version'

python3 - <<'PY'
from pathlib import Path
import re
import subprocess

root = Path.cwd()
files = subprocess.check_output(
    ['git', 'ls-files', '--cached', '--others', '--exclude-standard', '*.md'],
    text=True).splitlines()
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

git diff --check main -- .
git check-ignore -v application-local.yml .codex/ .superpowers/sdd/2026-08-01-streaming-ai-chat/task-5-brief.md
test "$(git ls-files ':(glob)**/application-local.yml' | wc -l | tr -d ' ')" = "0"
test "$(git ls-files .codex .superpowers | wc -l | tr -d ' ')" = "0"
test "$(find target -type f -name 'application-local.yml' -print | wc -l | tr -d ' ')" = "0"
```

敏感信息扫描的三个范围必须分开执行。脚本区分 `rg` 的退出码 0（发现匹配）、1（未发现匹配）和大于 1（执行失败）；工具错误会使脚本失败，不会被静默换算为 0。扫描仍只输出计数或失败范围/状态，不输出匹配内容：

```bash
set -eu
set -o pipefail
readonly SECRET_PATTERN='(?i)(sk-[a-z0-9_-]{20,}|gh[pousr]_[a-z0-9_]{20,}|github_pat_[a-z0-9_]{20,}|AIza[a-z0-9_-]{20,}|AKIA[0-9A-Z]{16}|-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----|(?:api[_-]?key|secret|token|password)\s*[:=]\s*\S{20,})'
SCAN_TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$SCAN_TMP_DIR"' EXIT

git ls-files -z > "$SCAN_TMP_DIR/tracked-files"
TRACKED_SECRET_MATCH_FILES=0
while IFS= read -r -d '' file; do
  if rg -q -I --pcre2 "$SECRET_PATTERN" -- "$file" 2> "$SCAN_TMP_DIR/rg-error"; then
    TRACKED_SECRET_MATCH_FILES=$((TRACKED_SECRET_MATCH_FILES + 1))
  else
    RG_STATUS=$?
    if [ "$RG_STATUS" -gt 1 ]; then
      printf 'SECRET_SCAN_ERROR scope=tracked status=%s\n' "$RG_STATUS" >&2
      exit "$RG_STATUS"
    fi
  fi
done < "$SCAN_TMP_DIR/tracked-files"

git diff --no-ext-diff --binary main -- . > "$SCAN_TMP_DIR/branch.diff"
if rg -q -I --pcre2 "$SECRET_PATTERN" -- "$SCAN_TMP_DIR/branch.diff" 2> "$SCAN_TMP_DIR/rg-error"; then
  BRANCH_DIFF_SECRET_MATCH=1
else
  RG_STATUS=$?
  if [ "$RG_STATUS" -eq 1 ]; then
    BRANCH_DIFF_SECRET_MATCH=0
  else
    printf 'SECRET_SCAN_ERROR scope=branch_diff status=%s\n' "$RG_STATUS" >&2
    exit "$RG_STATUS"
  fi
fi

if rg -l -I --pcre2 "$SECRET_PATTERN" target > "$SCAN_TMP_DIR/target-matches" 2> "$SCAN_TMP_DIR/rg-error"; then
  TARGET_SECRET_MATCH_FILES="$(wc -l < "$SCAN_TMP_DIR/target-matches" | tr -d ' ')"
else
  RG_STATUS=$?
  if [ "$RG_STATUS" -eq 1 ]; then
    TARGET_SECRET_MATCH_FILES=0
  else
    printf 'SECRET_SCAN_ERROR scope=target status=%s\n' "$RG_STATUS" >&2
    exit "$RG_STATUS"
  fi
fi

printf 'tracked=%s branch_diff=%s target=%s\n' \
  "$TRACKED_SECRET_MATCH_FILES" "$BRANCH_DIFF_SECRET_MATCH" "$TARGET_SECRET_MATCH_FILES"
test "$TRACKED_SECRET_MATCH_FILES" -eq 0
test "$BRANCH_DIFF_SECRET_MATCH" -eq 0
test "$TARGET_SECRET_MATCH_FILES" -eq 0
```

## 6. 测试统计

| 类别 | 执行项 | 通过 | 失败 | 错误 | 跳过/未执行 |
|---|---:|---:|---:|---:|---:|
| JUnit 测试 | 148 | 148 | 0 | 0 | 0 |
| Task 5 交付检查 | 6 | 6 | 0 | 0 | 0 |

交付检查统计：3 个预期上游 SSE 引用全部存在；检查 24 个 Markdown 文件中的 41 个相对链接，失效 0；`git diff --check main -- .` 无输出；`application-local.yml`、`.codex/` 和 `.superpowers/` 跟踪数为 0，构建产物中的本地配置数为 0；Git 索引文件、`main` 到工作树差异和 `target` 三个敏感信息扫描范围的计数均为 0。

## 7. 限制、风险与后续项

- 已知限制：测试使用本地替身，未验证真实供应商的连接池、代理、DNS resolver 和 SSE 兼容差异；静态敏感信息模式扫描不能替代密钥管理系统或人工安全审查。
- 风险与影响：`sse-timeout-ms=0` 依赖客户端或上游终止生命周期；DNS 阶段不受项目连接超时严格约束，获得响应 body 前也没有可由取消句柄关闭的资源。
- 后续项：主代理需独立审查整条分支，修复所有 Critical 和 Important 后重新执行相称验证；该步骤未由本 Task 5 实现者自行完成。

## 8. 结论

Task 5 工作树的 `./mvnw clean test` 已成功执行，148 项测试全部通过；应用入口字节码为 Java 8 major version 52。24 个 Markdown 文件中的 41 个相对链接均有效，差异和忽略规则检查符合预期，三个敏感信息扫描范围的计数均为 0。自动验证满足 Task 5 交付条件，独立审查仍由主代理完成。
