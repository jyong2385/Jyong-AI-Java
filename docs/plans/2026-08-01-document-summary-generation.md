# Document Summary Generation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a Java 8-compatible API that uses one AI call to generate every non-leaf section summary and the whole-document summary while preserving the input tree and leaf summaries.

**Architecture:** `DocumentSummaryController` delegates to an orchestration service that validates the input tree, renders a classpath prompt, invokes `AiChatService` once, parses JSON, and validates output invariants before returning it. Prompt and test fixtures live in dedicated resource directories and model output is never trusted without structural validation.

**Tech Stack:** Java 8, Spring Boot 2.7.18, Spring MVC, Bean Validation, Jackson, JUnit 5, MockMvc, AssertJ

## Global Constraints

- Keep Java source/target at 1.8 and avoid records or post-Java-8 APIs.
- Call `AiChatService#chat(String)` exactly once per valid summary request.
- Do not call real AI services or load `application-local.yml` in automated tests.
- Preserve root count, node count, node order, IDs, titles, children structure, and leaf summaries exactly.
- Require non-leaf summaries of 1-200 Unicode code points and `docSummary` of 1-300 Unicode code points.
- Return 400/`INVALID_REQUEST` for invalid input and 502/`AI_INVALID_SUMMARY_RESPONSE` for unusable model output.
- Keep prompt under `src/main/resources/prompts/document-summary/` and fixtures under `src/test/resources/test-data/document-summary/`.
- Never commit or package an API key.
- Follow RED-GREEN-REFACTOR and record verification evidence in this plan.

---

### Task 1: Document Summary Models and Input Semantics

**Files:**
- Create: `src/main/java/com/jyong/ai/document/model/SectionNode.java`
- Create: `src/main/java/com/jyong/ai/document/model/SectionNodeContent.java`
- Create: `src/main/java/com/jyong/ai/document/model/DocumentSummaryRequest.java`
- Create: `src/main/java/com/jyong/ai/document/model/DocumentSummaryResponse.java`
- Create: `src/main/java/com/jyong/ai/document/validation/InvalidDocumentSummaryRequestException.java`
- Create: `src/main/java/com/jyong/ai/document/validation/DocumentSummaryValidator.java`
- Test: `src/test/java/com/jyong/ai/document/validation/DocumentSummaryValidatorTests.java`

**Interfaces:**
- Produces: `void DocumentSummaryValidator.validateRequest(DocumentSummaryRequest request)`
- Produces JavaBean getters/setters for every JSON field from the design.

- [x] Write failing tests that build literal trees and reject duplicate node IDs, duplicate content IDs, unknown content IDs, and blank leaf summaries; include one valid multi-root tree.
- [x] Run `./mvnw -Dtest=DocumentSummaryValidatorTests test` and confirm compilation fails because the types do not exist.
- [x] Implement JavaBeans with recursive `@Valid`, `@NotBlank`, `@NotNull`, and `@Size(min=1)` constraints; initialize `children` and collection fields to empty lists only where an omitted JSON field must still be rejected by Bean Validation.
- [x] Implement DFS request validation using a `HashSet<String>` for node IDs and content IDs; throw `InvalidDocumentSummaryRequestException` with stable public Chinese messages.
- [x] Run the focused test and `./mvnw test`; expect all tests to pass.
- [x] Commit with `git commit -m "feat: add document summary input model"`.

---

### Task 2: Optimized Prompt Template and Dedicated Fixtures

**Files:**
- Create: `src/main/resources/prompts/document-summary/document-summary-prompt.txt`
- Create: `src/main/java/com/jyong/ai/document/prompt/PromptTemplateLoader.java`
- Create: `src/test/resources/test-data/document-summary/request.json`
- Create: `src/test/resources/test-data/document-summary/model-response.json`
- Create: `src/test/resources/test-data/document-summary/expected-response.json`
- Test: `src/test/java/com/jyong/ai/document/prompt/PromptTemplateLoaderTests.java`

**Interfaces:**
- Produces: `String PromptTemplateLoader.renderDocumentSummaryPrompt(String inputJson)`.
- Placeholder: exactly `{{DOCUMENT_SUMMARY_INPUT_JSON}}` once in the template.

- [x] Write a failing loader test that renders `{"sentinel":"值"}`, asserts the literal JSON appears once, the placeholder disappears, and the result contains leaf-preservation, 200/300-character, bottom-up, empty-content, pure-JSON, and no-extra-facts constraints.
- [x] Run `./mvnw -Dtest=PromptTemplateLoaderTests test`; expect compilation failure because the loader is absent.
- [x] Write the optimized Chinese prompt with sections for role, trusted inputs, immutable invariants, deterministic bottom-up algorithm, information boundaries, empty-content rules, length/expression rules, output schema, final checklist, and the single placeholder.
- [x] Implement loader with `ClassPathResource`, UTF-8 `InputStreamReader`, exact placeholder-count validation, and replacement without regex semantics.
- [x] Build `request.json` as a fictional multi-root R&D document with at least three levels, node-owned chunks, a branch without own chunks, and an empty parent that must receive `未提供可归纳内容`; create independent valid response/expected files.
- [x] Run the focused test and parse all three fixtures with Jackson in the test; expect PASS.
- [x] Commit with `git commit -m "feat: add document summary prompt and fixtures"`.

---

### Task 3: Model Output Validation and Single-Call Orchestration

**Files:**
- Create: `src/main/java/com/jyong/ai/document/exception/DocumentSummaryGenerationException.java`
- Modify: `src/main/java/com/jyong/ai/document/validation/DocumentSummaryValidator.java`
- Create: `src/main/java/com/jyong/ai/document/service/DocumentSummaryService.java`
- Create: `src/main/java/com/jyong/ai/document/service/AiDocumentSummaryService.java`
- Test: `src/test/java/com/jyong/ai/document/service/AiDocumentSummaryServiceTests.java`
- Modify test: `src/test/java/com/jyong/ai/document/validation/DocumentSummaryValidatorTests.java`

**Interfaces:**
- Produces: `DocumentSummaryResponse DocumentSummaryService.summarize(DocumentSummaryRequest request)`.
- Produces: `void DocumentSummaryValidator.validateResponse(DocumentSummaryRequest input, DocumentSummaryResponse output)`.
- Consumes: `AiChatService#chat(String)`, using `ChatResponse#getContent()` as pure JSON.

- [x] Add failing validator tests for changed root count, ID, title, child order, leaf summary, blank non-leaf summary, >200-code-point node summary, and >300-code-point document summary.
- [x] Add a failing service success test using fixture JSON, a recording fake `AiChatService`, real `ObjectMapper`, loader, and validator; assert exactly one call and exact expected response.
- [x] Add failing service tests for invalid model JSON and structurally modified model output; expect `DocumentSummaryGenerationException` without model text in its public message.
- [x] Run focused tests and confirm failures arise from missing response validation/service types.
- [x] Implement recursive position-by-position invariant validation using `String#codePointCount(0, length)` for lengths.
- [x] Implement the service: validate request, serialize only request fields, render prompt, call once, parse response, validate response, return it; wrap Jackson/model-output errors as `DocumentSummaryGenerationException`.
- [x] Run focused tests and the full suite; expect PASS.
- [x] Commit with `git commit -m "feat: orchestrate validated document summaries"`.

---

### Task 4: REST API and Safe Error Mapping

**Files:**
- Create: `src/main/java/com/jyong/ai/document/controller/DocumentSummaryController.java`
- Modify: `src/main/java/com/jyong/ai/exception/GlobalExceptionHandler.java`
- Test: `src/test/java/com/jyong/ai/document/controller/DocumentSummaryControllerTests.java`

**Interfaces:**
- Produces: `POST /api/ai/document-summary` accepting `@Valid DocumentSummaryRequest` and returning `DocumentSummaryResponse`.
- Maps `InvalidDocumentSummaryRequestException` to 400/`INVALID_REQUEST`.
- Maps `DocumentSummaryGenerationException` to 502/`AI_INVALID_SUMMARY_RESPONSE`.

- [x] Write failing `@WebMvcTest` tests for fixture-based 200 response, missing tree Bean Validation 400, semantic exception 400, and generation exception 502; assert no internal cause or model output leaks.
- [x] Run `./mvnw -Dtest=DocumentSummaryControllerTests test` and confirm compilation fails because the controller is absent.
- [x] Implement constructor-injected controller with one POST method.
- [x] Add explicit exception handlers returning existing `ErrorResponse` and stable Chinese public messages.
- [x] Run focused and full tests; expect PASS.
- [x] Commit with `git commit -m "feat: expose document summary API"`.

---

### Task 5: Documentation, Security, and Final Verification

**Files:**
- Modify: `README.md`
- Modify: `docs/plans/2026-08-01-document-summary-generation.md`

**Interfaces:**
- Documents endpoint request, prompt/fixture locations, local profile, curl example, validation behavior, and single-call limitation.

- [x] Update README without including a key; show `./mvnw spring-boot:run -Dspring-boot.run.profiles=local` and the summary endpoint using `request.json`.
- [x] Run `./mvnw clean test`; record total tests with zero failures/errors/skips.
- [x] Run `javap -verbose target/classes/com/jyong/ai/JyongAiApplication.class` and confirm major version 52.
- [x] Run `git diff --check`, `git status --short`, `git check-ignore -v application-local.yml`, and scan tracked/diff/build files for key patterns.
- [x] Mark checkboxes and append exact verification evidence to `## Completion Record`.
- [x] Commit with `git commit -m "docs: document summary generation workflow"`.

## Completion Record

Completed on 2026-08-01 on branch `codex/init-spring-boot-ai`.

- Added the optimized prompt, strict tree/leaf/output validation, single-call summary orchestration, REST API, safe error mapping, and dedicated request/model/expected fixtures.
- Independent review found and prompted a regression-tested fix for null elements in tree/content arrays; these now produce a stable invalid-request error instead of a null-pointer failure.
- `./mvnw clean test`: BUILD SUCCESS; 36 tests run, 0 failures, 0 errors, 0 skipped.
- `javap -verbose target/classes/com/jyong/ai/JyongAiApplication.class`: major version 52 (Java 8 bytecode).
- `application-local.yml` remains ignored by Git and is not copied into `target`.
- `git diff --check` and credential-pattern scans of the diff, tracked files, and build output returned no findings.
