# 本地 AI 密钥配置迁移计划

## 目标

移除受版本控制配置中的明文 API Key，将密钥迁移到仅供本机显式加载、不会提交或打包的配置文件。

## 实施步骤

- [x] 将 `src/main/resources/application.yml` 的 API Key 恢复为仅从 `AI_API_KEY` 环境变量读取。
- [x] 在项目根目录创建 `application-local.yml`，保存本机 DeepSeek 配置与密钥。
- [x] 确认 `.gitignore` 忽略 `application-local.yml`。
- [x] 使用 `--spring.profiles.active=local` 验证本地配置可加载，但不发起真实模型请求。
- [x] 检查 Git 差异，确认密钥未出现在任何待提交文件中。

## 使用方式

```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

## 安全约束

- `application-local.yml` 位于项目根目录，不放入 `src/main/resources`，避免被复制到构建产物。
- 文件必须保持未跟踪状态且命中 `.gitignore`。
- 已暴露的旧密钥仍需在服务商控制台撤销并重新生成。

## 完成记录

- `git check-ignore -v application-local.yml`：确认命中忽略规则。
- local profile 启动成功，未发起任何模型请求，随后正常停止。
- Git 差异和 `target/` 构建产物中未发现密钥。
