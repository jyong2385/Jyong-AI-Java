# Spring Boot AI Foundation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a Java 8-compatible Spring Boot learning project with a provider-neutral chat API, a default local mock provider, and an OpenAI-compatible provider.

**Architecture:** A Spring MVC controller accepts the project-owned request model and delegates to `AiChatService`. Conditional service implementations provide either deterministic local responses or map requests to `/v1/chat/completions`; all failures are converted to a stable project-owned error response.

**Tech Stack:** Java 8, Maven, Spring Boot 2.7.18, Spring MVC, Bean Validation, RestTemplate, JUnit 5, MockMvc, MockRestServiceServer

## Global Constraints

- Compile source and target bytecode for Java 8.
- Use Maven coordinates `com.jyong:jyong-ai` and root package `com.jyong.ai`.
- Default to `ai.provider=mock`; the application must run without an API key.
- Read secrets only from external configuration and never log them.
- Keep the API provider-neutral and do not expose upstream DTOs.
- Do not add databases, authentication, streaming, tool calling, images, conversation persistence, vector search, or agents.
- Follow test-driven development: observe each focused test fail for the intended missing behavior before adding production code.
- Update this document's checkboxes and completion record as tasks finish.

---

## File Map

- `pom.xml`: Java 8 and Spring Boot dependency/build configuration.
- `.gitignore`: Maven, IDE, local configuration, and secret exclusions.
- `src/main/java/com/jyong/ai/JyongAiApplication.java`: application entry point and typed configuration enablement.
- `src/main/java/com/jyong/ai/config/AiProperties.java`: provider and OpenAI-compatible settings.
- `src/main/java/com/jyong/ai/config/RestTemplateConfig.java`: timeout-configured HTTP client bean.
- `src/main/java/com/jyong/ai/model/ChatRequest.java`: validated public request.
- `src/main/java/com/jyong/ai/model/ChatResponse.java`: provider-neutral success response.
- `src/main/java/com/jyong/ai/model/ErrorResponse.java`: stable public error response.
- `src/main/java/com/jyong/ai/service/AiChatService.java`: provider-neutral service boundary.
- `src/main/java/com/jyong/ai/service/impl/MockAiChatService.java`: deterministic local provider.
- `src/main/java/com/jyong/ai/service/impl/OpenAiCompatibleChatService.java`: upstream protocol adapter.
- `src/main/java/com/jyong/ai/controller/AiChatController.java`: `/api/ai/chat` endpoint.
- `src/main/java/com/jyong/ai/exception/AiServiceException.java`: categorized upstream failure.
- `src/main/java/com/jyong/ai/exception/GlobalExceptionHandler.java`: validation and upstream error mapping.
- `src/main/resources/application.yml`: safe defaults and environment-variable overrides.
- `src/test/**`: context, service, controller, configuration, and HTTP-adapter tests.
- `README.md`: prerequisites, commands, configuration, examples, and project structure.

---

### Task 1: Maven Application Skeleton and Typed Configuration

**Files:**
- Create: `pom.xml`
- Modify: `.gitignore`
- Create: `src/main/java/com/jyong/ai/JyongAiApplication.java`
- Create: `src/main/java/com/jyong/ai/config/AiProperties.java`
- Create: `src/main/resources/application.yml`
- Test: `src/test/java/com/jyong/ai/JyongAiApplicationTests.java`
- Test: `src/test/java/com/jyong/ai/config/AiPropertiesTests.java`

**Interfaces:**
- Produces: `AiProperties#getProvider(): String`
- Produces: `AiProperties#getOpenaiCompatible(): OpenAiCompatible`
- Produces nested getters for `baseUrl`, `apiKey`, `model`, `connectTimeoutMs`, and `readTimeoutMs`

- [x] **Step 1: Create the Maven build needed to compile tests**

Create `pom.xml` with parent `org.springframework.boot:spring-boot-starter-parent:2.7.18`, Java version `1.8`, dependencies `spring-boot-starter-web`, `spring-boot-starter-validation`, `spring-boot-configuration-processor` (optional), and `spring-boot-starter-test` (test scope), plus `spring-boot-maven-plugin`.

- [x] **Step 2: Write failing configuration binding tests**

Use `ApplicationContextRunner` to start a context with `@EnableConfigurationProperties(AiProperties.class)`. Assert defaults are `mock`, `https://api.openai.com`, empty key, `gpt-3.5-turbo`, `5000`, and `30000`; add a second test with properties that asserts every value is overridden.

- [x] **Step 3: Run tests and verify the intended failure**

Run: `mvn -Dtest=AiPropertiesTests test`

Expected: compilation failure because `AiProperties` does not exist.

- [x] **Step 4: Implement the minimal application and properties classes**

Create `JyongAiApplication` with `@SpringBootApplication`, `@EnableConfigurationProperties(AiProperties.class)`, and `main`. Create mutable JavaBean `AiProperties` annotated `@ConfigurationProperties(prefix = "ai")`, with provider default `mock` and nested `OpenAiCompatible` defaults matching Step 2. Avoid records and APIs newer than Java 8.

- [x] **Step 5: Add safe default YAML and ignore generated/local files**

Add the six `ai` properties to `application.yml`, backed by `AI_PROVIDER`, `AI_BASE_URL`, `AI_API_KEY`, `AI_MODEL`, `AI_CONNECT_TIMEOUT_MS`, and `AI_READ_TIMEOUT_MS`. Extend `.gitignore` with `target/`, `.idea/`, `*.iml`, `.env`, and `application-local.yml`.

- [x] **Step 6: Add and run the context smoke test**

Write `@SpringBootTest` test `contextLoads()`. Run: `mvn -Dtest=AiPropertiesTests,JyongAiApplicationTests test`. Expected: PASS.

- [x] **Step 7: Commit**

```bash
git add pom.xml .gitignore src/main src/test
git commit -m "build: initialize Java 8 Spring Boot project"
```

---

### Task 2: Provider-Neutral Models and Mock Service

**Files:**
- Create: `src/main/java/com/jyong/ai/model/ChatRequest.java`
- Create: `src/main/java/com/jyong/ai/model/ChatResponse.java`
- Create: `src/main/java/com/jyong/ai/service/AiChatService.java`
- Create: `src/main/java/com/jyong/ai/service/impl/MockAiChatService.java`
- Test: `src/test/java/com/jyong/ai/service/impl/MockAiChatServiceTests.java`

**Interfaces:**
- Produces: `ChatResponse AiChatService.chat(String message)`
- Produces: `ChatRequest#getMessage()/setMessage(String)`
- Produces: immutable `ChatResponse(String content, String provider, String model)` with getters

- [x] **Step 1: Write the failing mock service test**

Instantiate `MockAiChatService`, call `chat("什么是大语言模型？")`, and assert content is `"Mock AI 收到消息：什么是大语言模型？"`, provider is `mock`, and model is `mock-model`.

- [x] **Step 2: Run the focused test and verify RED**

Run: `mvn -Dtest=MockAiChatServiceTests test`

Expected: compilation failure because the service and response types do not exist.

- [x] **Step 3: Implement the service boundary and deterministic mock**

Define `AiChatService#chat(String)`. Implement `MockAiChatService` with `@Service` and `@ConditionalOnProperty(name="ai.provider", havingValue="mock", matchIfMissing=true)`. Return the exact response asserted by the test.

- [x] **Step 4: Add the validated request model**

Create `ChatRequest` with `@NotBlank(message="message 不能为空")` and `@Size(max=4000, message="message 长度不能超过 4000 个字符")` on `message`, plus a no-argument constructor and getter/setter for Jackson.

- [x] **Step 5: Run the focused and full tests**

Run: `mvn -Dtest=MockAiChatServiceTests test`, then `mvn test`. Expected: PASS.

- [x] **Step 6: Commit**

```bash
git add src/main/java/com/jyong/ai/model src/main/java/com/jyong/ai/service src/test/java/com/jyong/ai/service
git commit -m "feat: add provider-neutral mock chat service"
```

---

### Task 3: Chat HTTP API, Validation, and Stable Errors

**Files:**
- Create: `src/main/java/com/jyong/ai/model/ErrorResponse.java`
- Create: `src/main/java/com/jyong/ai/controller/AiChatController.java`
- Create: `src/main/java/com/jyong/ai/exception/GlobalExceptionHandler.java`
- Test: `src/test/java/com/jyong/ai/controller/AiChatControllerTests.java`

**Interfaces:**
- Consumes: `AiChatService#chat(String)` and `ChatRequest#getMessage()`
- Produces: `POST /api/ai/chat` accepting `ChatRequest` and returning `ChatResponse`
- Produces: `ErrorResponse(String code, String message, Instant timestamp)` with getters

- [x] **Step 1: Write failing MockMvc success test**

Use `@WebMvcTest(AiChatController.class)`, mock `AiChatService`, return `new ChatResponse("回答", "mock", "mock-model")`, POST JSON `{"message":"问题"}`, and assert 200 plus all three JSON fields.

- [x] **Step 2: Write failing validation tests**

POST `{}`, `{"message":"   "}`, and a 4001-character message. Assert status 400, code `INVALID_REQUEST`, and the corresponding validation message. Do not assert the exact timestamp.

- [x] **Step 3: Run tests and verify RED**

Run: `mvn -Dtest=AiChatControllerTests test`

Expected: compilation failure because the controller and error handler do not exist.

- [x] **Step 4: Implement controller and error DTO**

Create a constructor-injected `@RestController` with base path `/api/ai`; its `@PostMapping("/chat")` method accepts `@Valid @RequestBody ChatRequest`, trims the message, and delegates to the service. Create `ErrorResponse` with code, message, and `Instant` timestamp.

- [x] **Step 5: Implement deterministic validation error mapping**

Create `@RestControllerAdvice`. Handle `MethodArgumentNotValidException`, select the first field error after sorting by field then message, and return 400 with `INVALID_REQUEST`. Handle unreadable JSON as 400 with message `请求体格式错误`.

- [x] **Step 6: Run controller and full tests**

Run: `mvn -Dtest=AiChatControllerTests test`, then `mvn test`. Expected: PASS.

- [x] **Step 7: Commit**

```bash
git add src/main/java/com/jyong/ai/controller src/main/java/com/jyong/ai/exception src/main/java/com/jyong/ai/model/ErrorResponse.java src/test/java/com/jyong/ai/controller
git commit -m "feat: expose validated AI chat endpoint"
```

---

### Task 4: OpenAI-Compatible Provider and Upstream Failure Mapping

**Files:**
- Create: `src/main/java/com/jyong/ai/config/RestTemplateConfig.java`
- Create: `src/main/java/com/jyong/ai/exception/AiServiceException.java`
- Create: `src/main/java/com/jyong/ai/service/impl/OpenAiCompatibleChatService.java`
- Modify: `src/main/java/com/jyong/ai/exception/GlobalExceptionHandler.java`
- Test: `src/test/java/com/jyong/ai/service/impl/OpenAiCompatibleChatServiceTests.java`
- Test: `src/test/java/com/jyong/ai/config/OpenAiCompatibleConfigurationTests.java`
- Modify test: `src/test/java/com/jyong/ai/controller/AiChatControllerTests.java`

**Interfaces:**
- Consumes: `AiProperties`, `RestTemplate`, and `AiChatService#chat(String)`
- Produces: conditional `OpenAiCompatibleChatService` for `ai.provider=openai-compatible`
- Produces: `AiServiceException#getCode()` and `getHttpStatus()`

- [x] **Step 1: Write failing successful-adapter test**

Build `RestTemplate`, bind `MockRestServiceServer`, construct properties with base URL `https://example.test`, key `secret`, and model `demo-model`, then call `chat("hello")`. Expect POST `/v1/chat/completions`, `Authorization: Bearer secret`, JSON containing the model and one `user` message, and respond with `{"choices":[{"message":{"content":"world"}}]}`. Assert content `world`, provider `openai-compatible`, and model `demo-model`.

- [x] **Step 2: Write failing malformed-response and HTTP-error tests**

Return `{"choices":[]}` and assert `AiServiceException` code `UPSTREAM_INVALID_RESPONSE`. Return upstream 401 and assert code `UPSTREAM_AUTH_ERROR`. Return upstream 500 and assert code `UPSTREAM_ERROR`.

- [x] **Step 3: Run adapter tests and verify RED**

Run: `mvn -Dtest=OpenAiCompatibleChatServiceTests test`

Expected: compilation failure because the adapter and exception do not exist.

- [x] **Step 4: Implement timeout-configured RestTemplate**

Create a `@Configuration` bean using `RestTemplateBuilder#setConnectTimeout(Duration.ofMillis(...))` and `setReadTimeout(...)`, taking values from `AiProperties`.

- [x] **Step 5: Implement the minimal protocol adapter**

Create a conditional service for `openai-compatible`. In its constructor reject blank API keys with `IllegalStateException("AI_API_KEY must be configured when ai.provider=openai-compatible")`. Build request DTOs/maps for `model` and a single `{role:user, content:message}` entry, set bearer authentication, and call the normalized base URL plus `/v1/chat/completions`. Parse only `choices[0].message.content` and reject blank/missing content.

- [x] **Step 6: Map upstream exceptions without leaking details**

Define `AiServiceException(code, publicMessage, HttpStatus, cause)`. Map upstream 401/403 to `UPSTREAM_AUTH_ERROR`/502, resource-access timeout to `UPSTREAM_TIMEOUT`/504, malformed response to `UPSTREAM_INVALID_RESPONSE`/502, and all other upstream errors to `UPSTREAM_ERROR`/502. Extend `GlobalExceptionHandler` to return these public fields.

- [x] **Step 7: Test conditional provider selection and missing-key startup failure**

With `ApplicationContextRunner`, verify default properties expose exactly one `AiChatService` of type `MockAiChatService`; verify `ai.provider=openai-compatible` plus a key exposes exactly one `OpenAiCompatibleChatService`; verify the same provider without a key fails startup with the exact configuration message.

- [x] **Step 8: Add controller exception mapping test**

Make the mocked service throw `new AiServiceException("UPSTREAM_TIMEOUT", "AI 服务响应超时", HttpStatus.GATEWAY_TIMEOUT, cause)`. Assert HTTP 504 and the public code/message, with no cause or secret in the JSON.

- [x] **Step 9: Run focused and complete tests**

Run: `mvn -Dtest=OpenAiCompatibleChatServiceTests,OpenAiCompatibleConfigurationTests,AiChatControllerTests test`, then `mvn test`. Expected: PASS.

- [x] **Step 10: Commit**

```bash
git add src/main/java/com/jyong/ai/config src/main/java/com/jyong/ai/exception src/main/java/com/jyong/ai/service/impl/OpenAiCompatibleChatService.java src/test
git commit -m "feat: add OpenAI-compatible chat provider"
```

---

### Task 5: Learning Documentation and End-to-End Verification

**Files:**
- Create: `README.md`
- Modify: `docs/plans/2026-08-01-spring-boot-ai-foundation.md`

**Interfaces:**
- Documents: Java 8+, Maven 3.6+, `mvn spring-boot:run`, `mvn test`, configuration variables, and curl examples.

- [x] **Step 1: Write README with reproducible commands**

Document project purpose, architecture tree, prerequisites, test/start commands, mock curl request/response, environment variables, OpenAI-compatible startup command, error format, and suggested future learning topics. Explicitly warn against committing API keys.

- [x] **Step 2: Run the complete automated verification**

Run: `mvn clean test`

Expected: BUILD SUCCESS with all tests passing and no test failures or errors.

- [x] **Step 3: Run a local mock-provider smoke test**

Start with `mvn spring-boot:run`, wait for port 8080, POST `{"message":"你好"}` to `http://localhost:8080/api/ai/chat`, and assert HTTP 200 plus provider `mock`. Stop only the process started for this check.

- [x] **Step 4: Verify repository hygiene**

Run `git diff --check`, `git status --short`, and inspect tracked files with `git ls-files`. Confirm no key, `.env`, IDE workspace, build output, or unrelated user file is staged.

- [x] **Step 5: Record completion evidence**

Check completed steps in this plan and append the executed verification commands, test count, result, and any environment limitations under `## Completion Record`.

- [x] **Step 6: Commit documentation and plan record**

```bash
git add README.md docs/plans/2026-08-01-spring-boot-ai-foundation.md
git commit -m "docs: add AI project learning guide"
```

## Completion Record

Completed on 2026-08-01 on branch `codex/init-spring-boot-ai`.

- Added Maven Wrapper 3.9.7 because the development machine had no global `mvn` command.
- `./mvnw clean test`: BUILD SUCCESS; 19 tests, 0 failures, 0 errors, 0 skipped.
- Tests ran with the locally available JDK 17; `javap -verbose target/classes/com/jyong/ai/JyongAiApplication.class` reports major version 52 (Java 8 bytecode). A native JDK 8 test run remains recommended in CI.
- Independent review regressions cover null upstream choices and distinguish real timeouts (504) from other network failures (502).
- Local smoke test: `POST /api/ai/chat` with `{"message":"你好"}` returned HTTP 200 and `{"content":"Mock AI 收到消息：你好","provider":"mock","model":"mock-model"}`.
- `git diff --check`: no whitespace errors.
- No API key, `.env`, IDE workspace, or build output is included in the implementation changes.
