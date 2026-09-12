# 知识库切片向量化本地限流实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**目标：** 为知识库切片向量化调用提供单机内存的统一 QPS、并发、批处理和有限重试保护；对模型限流和 503 等临时故障采用延迟重试，避免瞬时失败直接中断文档处理。

### 本次补充：Token 感知批处理与 TPM 限流

- [ ] 增加可替换的 token 估算器，按单批最大切片数和最大 token 数动态组批。
- [ ] 在现有 JVM 限流器中增加可选 TPM 令牌桶，和 QPS、并发许可共同生效。
- [ ] 让重试再次申请对应 token 配额，避免重试流量绕过 TPM 限制。
- [ ] 补充 token 超限、动态组批、TPM 等待和完整回归测试，并更新设计、功能和测试文档。

**架构：** 以 `EmbeddingClient` 作为真实模型客户端端口，由 `RateLimitedEmbeddingClient` 负责分批和重试，由 `InMemoryEmbeddingRateLimiter` 负责全局请求速率与在途并发。上层文档任务仍负责同时处理多少个文档，本组件不创建无限线程。

**技术栈：** Java 8、Spring Boot 2.7.18、JDK 并发工具、JUnit 5、AssertJ。

**设计文档：** `docs/designs/2026-09-11-embedding-rate-limit-design.md`

## 全局约束

- 只实现单机 JVM 内存限流，不引入 Redis 或第三方限流依赖。
- 生产实现放在 `src/main`，测试仅验证调用行为。
- 所有公共接口和并发边界使用中文注释说明原因。
- 重要任务必须有中文测试报告。
- 保持 Java 8 兼容，不使用高版本 API。

---

### Task 1：限流核心

**Files:**
- Create: `src/main/java/com/jyong/ai/embedding/EmbeddingClient.java`
- Create: `src/main/java/com/jyong/ai/embedding/EmbeddingRateLimiter.java`
- Create: `src/main/java/com/jyong/ai/embedding/InMemoryEmbeddingRateLimiter.java`
- Create: `src/main/java/com/jyong/ai/embedding/EmbeddingRateLimitException.java`
- Test: `src/test/java/com/jyong/ai/embedding/InMemoryEmbeddingRateLimiterTests.java`

**接口：** `EmbeddingRateLimiter.execute(Callable<T>)` 获取并发许可和速率时间片，执行完成后释放许可。

- [x] 先编写并运行测试：验证最大并发、等待超时、异常后许可释放和线程中断。
- [x] 实现最小线程安全限流器：`Semaphore` 控制并发，单调时钟控制请求间隔。
- [x] 重新运行专项测试并确认通过。

### Task 2：批量调用与重试

**Files:**
- Create: `src/main/java/com/jyong/ai/embedding/EmbeddingTransientException.java`
- Create: `src/main/java/com/jyong/ai/embedding/RateLimitedEmbeddingClient.java`
- Test: `src/test/java/com/jyong/ai/embedding/RateLimitedEmbeddingClientTests.java`

**接口：** `embedInBatches(List<String>, int)` 按批大小顺序调用客户端并返回顺序一致的结果列表。

- [x] 先编写并运行测试：验证批处理、顺序保持、可重试异常退避、非可重试异常不重试和空输入。
- [x] 实现批处理、重试次数、指数退避和随机抖动上限。
- [x] 重新运行专项测试并确认通过。

### Task 3：Spring 配置与文档

**Files:**
- Create: `src/main/java/com/jyong/ai/config/EmbeddingRateLimitProperties.java`
- Modify: `src/main/resources/application.yml`
- Modify: `docs/PROJECT_STRUCTURE.md`
- Create: `docs/features/embedding-rate-limit.md`
- Create: `docs/testing/2026-09-11-embedding-rate-limit-test-report.md`

- [x] 增加 `ai.embedding.rate-limit` 配置绑定和边界校验。
- [x] 增加安全默认值和示例配置，不接入真实密钥。
- [x] 补充功能说明、测试报告和项目结构导航。
- [x] 运行完整 Maven 测试、Java 8 字节码检查和 `git diff --check`。
- [ ] 提交开发分支；完整验证后再合并 `main`。

### 本次补充：临时限流与 503 延迟重试

- [x] 将本地限流等待超时纳入批次重试，不直接把可恢复的限流失败抛给文档任务。
- [x] 将默认首次退避调整为 3 秒，后续按指数递增并受最大退避限制。
- [x] 保持参数错误、鉴权失败和其他不可重试异常不重试。
- [x] 补充限流失败重试、退避配置和回归测试，并更新设计、功能和测试文档。

### 本次补充：Token 感知批处理与 TPM 限流

- [x] 增加可替换的 token 估算器，按单批最大切片数和最大 token 数动态组批。
- [x] 在现有 JVM 限流器中增加可选 TPM 令牌桶，和 QPS、并发许可共同生效。
- [x] 让重试再次申请对应 token 配额，避免重试流量绕过 TPM 限制。
- [x] 补充 token 超限、动态组批、TPM 等待和完整回归测试，并更新设计、功能和测试文档。

## 完成记录

- 当前状态：Token 感知组批和 TPM 限流补充实现与验证完成，已提交开发分支，待合并 `main`。
- 验证结果：165/165 测试通过；Java 8 major version 52；`git diff --check` 通过。
