# API Call Skill Generation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a Skill management module that turns completed REST debug executions and completed automation runs into sanitized, executable Skill ZIP packages.

**Architecture:** Persist a complete sanitized REST execution trace alongside the existing call log, then let a backend `SkillGenerationService` normalize either a trace or automation report into a file map. Persist the file map as JSON in `sec_generated_skill`; preview reads the map and download creates a ZIP on demand. Vue consumes focused APIs and exposes generation from the existing debug/report dialogs plus a new management page.

**Tech Stack:** Spring Boot 3.2, Java 21, MyBatis-Plus, Jackson, JUnit 5, Vue 3, Element Plus, Vitest, Python standard library for generated `invoke.py`.

## Global Constraints

- Support REST debug and completed automation runs only; WebSocket and gRPC are excluded from generation.
- Never persist or package real authorization, token, cookie, key, secret, password, or equivalent sensitive values.
- Emit sensitive values as `${ENV_NAME}` placeholders and leave `.env.example` values empty.
- Preserve existing debug, automation, authentication, and permission behavior outside the requested feature.
- Generation and deletion require `ADMIN`; list, preview, and download require an authenticated user.
- A repeated source updates after explicit user confirmation instead of silently creating an indistinguishable duplicate.

## File Map

- Create `security-alert-platform/src/main/java/com/sec/alert/apimgr/entity/GeneratedSkillEntity.java`: persisted Skill metadata and normalized file map.
- Create `security-alert-platform/src/main/java/com/sec/alert/apimgr/mapper/GeneratedSkillMapper.java`: MyBatis mapper.
- Create `security-alert-platform/src/main/java/com/sec/alert/apimgr/service/SkillSanitizer.java`: deterministic sensitive-value replacement and environment-variable collection.
- Create `security-alert-platform/src/main/java/com/sec/alert/apimgr/service/SkillGenerationService.java`: source loading, package generation, CRUD, and ZIP output.
- Create `security-alert-platform/src/main/java/com/sec/alert/apimgr/controller/GeneratedSkillController.java`: REST API for generation and management.
- Create `security-alert-platform/src/test/java/com/sec/alert/apimgr/service/SkillSanitizerTest.java` and `SkillGenerationServiceTest.java`.
- Modify `ApiCallLogEntity.java`, `ApiExecutionService.java`, and the call-log schema setup to persist and expose `executionId` plus the sanitized trace.
- Modify `AutomationTestController.java` only if a small source-summary endpoint is required; generation should otherwise consume existing run detail.
- Create `alert-web/src/api/skill.js` and `alert-web/src/views/apimgr/SkillView.vue`.
- Modify `alert-web/src/api/apimgr.js`, `alert-web/src/api/automation.js`, `alert-web/src/views/alert/AlertListView.vue`, `alert-web/src/views/automation/AutomationTestView.vue`, `alert-web/src/router/index.js`, and `alert-web/src/views/layout/PlatformLayout.vue`.
- Create focused frontend tests under `alert-web/src/views/apimgr/skillGeneration.test.js` for dialog payload and source gating.

---

### Task 1: Persist REST execution traces

**Files:**
- Modify: `security-alert-platform/src/main/java/com/sec/alert/apimgr/entity/ApiCallLogEntity.java`
- Modify: `security-alert-platform/src/main/java/com/sec/alert/apimgr/service/ApiExecutionService.java`
- Modify: `security-alert-platform/src/main/java/com/sec/alert/apimgr/controller/ApiInterfaceController.java`
- Modify: `security-alert-platform/src/main/resources/db/migration/V2__operation_audit.sql` or the existing API call-log schema initializer used by the service
- Test: `security-alert-platform/src/test/java/com/sec/alert/apimgr/service/ApiProtocolDebugServiceTest.java` and a new `ApiExecutionServiceTest.java`

**Interfaces:**
- Add `traceJson` to `ApiCallLogEntity`.
- Make `ApiExecutionService.call` return `executionId` in its result map for completed REST calls.
- Add `ApiExecutionService.getExecutionTrace(Long executionId)` returning a sanitized `Map<String,Object>`.

- [ ] **Step 1: Write failing tests** asserting a successful call result contains `executionId`, its trace includes request/response/variables/assertions/operationResults, and an unsuccessful HTTP response still creates a trace.
- [ ] **Step 2: Run the focused Maven tests** with `mvn -Dtest=ApiExecutionServiceTest test`; verify failure because the result has no execution ID or trace.
- [ ] **Step 3: Add the trace column/entity field and create/update the log row around execution.** Store only `safeLogParams` plus the response and flow metadata; strip `__environment`, `__cookies`, and secrets before serialization.
- [ ] **Step 4: Return the log ID as `executionId` and expose a service lookup that rejects missing or non-REST sources with `BusinessException(404/400, ...)`.
- [ ] **Step 5: Run the focused tests and the existing API service tests; verify all pass.
- [ ] **Step 6: Commit** with `git add security-alert-platform/src/main/java security-alert-platform/src/main/resources security-alert-platform/src/test/java && git commit -m "feat: persist API execution traces"`.

### Task 2: Build deterministic sanitization and Skill files

**Files:**
- Create: `security-alert-platform/src/main/java/com/sec/alert/apimgr/service/SkillSanitizer.java`
- Create: `security-alert-platform/src/main/java/com/sec/alert/apimgr/service/SkillGenerationService.java`
- Create: `security-alert-platform/src/test/java/com/sec/alert/apimgr/service/SkillSanitizerTest.java`
- Create: `security-alert-platform/src/test/java/com/sec/alert/apimgr/service/SkillGenerationServiceTest.java`

**Interfaces:**
- `SkillSanitizer.SanitizedPayload sanitize(Object value)` returns the transformed value and ordered `Map<String,String> environmentVariables`.
- `SkillGenerationService.generateFromDebug(Long executionId, String name, String description, String operator)` returns `GeneratedSkillEntity`.
- `SkillGenerationService.generateFromAutomation(Long runId, String name, String description, String operator)` returns `GeneratedSkillEntity`.
- The normalized file map always contains `SKILL.md`, `agents/openai.yaml`, `scripts/invoke.py`, `references/api-flow.md`, and `.env.example`.

- [ ] **Step 1: Write sanitizer tests** for Authorization, Cookie, bearer tokens, nested password/token fields, URL query secrets, ordinary fields, and deterministic variable names.
- [ ] **Step 2: Run `mvn -Dtest=SkillSanitizerTest test`; verify the tests fail because the sanitizer does not exist.
- [ ] **Step 3: Implement recursive map/list/string sanitization.** Match sensitive field names case-insensitively, replace values with `${ENV_NAME}`, preserve non-sensitive values, and collect unique variables in insertion order.
- [ ] **Step 4: Write generation tests** asserting both source types produce the five required files, preserve step order and assertions, include `.env.example` entries with empty values, and never include a fixture secret.
- [ ] **Step 5: Run `mvn -Dtest=SkillGenerationServiceTest test`; verify failure only at missing persistence dependencies or unimplemented generation methods.
- [ ] **Step 6: Implement file rendering.** Use Python standard library in `invoke.py`, render `SKILL.md` imperatively with trigger and replay instructions, and render `openai.yaml` with deterministic display metadata.
- [ ] **Step 7: Re-run both focused test classes and inspect a generated fixture file map for exact paths and placeholder output.
- [ ] **Step 8: Commit** with `git add security-alert-platform/src/main/java/com/sec/alert/apimgr/service security-alert-platform/src/test/java/com/sec/alert/apimgr/service && git commit -m "feat: generate sanitized Skill files"`.

### Task 3: Persist and expose Skill management APIs

**Files:**
- Create: `security-alert-platform/src/main/java/com/sec/alert/apimgr/entity/GeneratedSkillEntity.java`
- Create: `security-alert-platform/src/main/java/com/sec/alert/apimgr/mapper/GeneratedSkillMapper.java`
- Create: `security-alert-platform/src/main/java/com/sec/alert/apimgr/controller/GeneratedSkillController.java`
- Modify: `security-alert-platform/src/main/java/com/sec/alert/apimgr/service/SkillGenerationService.java`
- Modify: `security-alert-platform/src/main/resources/db/schema.sql` and `mysql-schema.sql` if those are the authoritative bootstrap schemas
- Test: `security-alert-platform/src/test/java/com/sec/alert/apimgr/service/SkillGenerationServiceTest.java` and a new `GeneratedSkillControllerTest.java`

**Interfaces:**
- `POST /api/v1/apimgr/skills/from-debug/{executionId}` and `/from-automation/{runId}` accept `{name, description, replace}` and return the Skill metadata.
- `GET /api/v1/apimgr/skills` accepts `pageNum`, `pageSize`, `keyword`, and `sourceType`.
- `GET /api/v1/apimgr/skills/{id}` returns metadata plus file map and environment variable names.
- `GET /api/v1/apimgr/skills/{id}/download` returns `application/zip`.
- `DELETE /api/v1/apimgr/skills/{id}` is ADMIN-only.

- [ ] **Step 1: Write controller tests** for authenticated list/detail/download, ADMIN-only generation/delete, missing source, running automation run, and duplicate source without `replace`.
- [ ] **Step 2: Run `mvn -Dtest=GeneratedSkillControllerTest test`; verify expected failures before the entity, mapper, and controller exist.
- [ ] **Step 3: Add the `sec_generated_skill` table with JSON text columns, source uniqueness lookup, timestamps, and soft-delete compatibility with `BaseEntity`.
- [ ] **Step 4: Implement service persistence and duplicate replacement.** Reject replacement unless `replace=true`; update the existing row for the same source type/source ID.
- [ ] **Step 5: Implement controller annotations and ZIP generation.** Set `Content-Disposition` to a safe `<skill-name>.zip`; run the sanitizer one final time before ZIP entries are written.
- [ ] **Step 6: Run focused controller/service tests plus `mvn test`; verify existing auth and automation tests remain green.
- [ ] **Step 7: Commit** with `git add security-alert-platform/src/main/java security-alert-platform/src/main/resources security-alert-platform/src/test/java && git commit -m "feat: add Skill management APIs"`.

### Task 4: Add frontend Skill management page and API client

**Files:**
- Create: `alert-web/src/api/skill.js`
- Create: `alert-web/src/views/apimgr/SkillView.vue`
- Modify: `alert-web/src/router/index.js`
- Modify: `alert-web/src/views/layout/PlatformLayout.vue`
- Test: `alert-web/src/views/apimgr/skillGeneration.test.js`

**Interfaces:**
- API helpers: `getSkills(params)`, `getSkill(id)`, `generateSkillFromDebug(executionId, data)`, `generateSkillFromAutomation(runId, data)`, `downloadSkill(id)`, `deleteSkill(id)`.
- The page consumes list/detail responses and displays file previews without modifying file contents.

- [ ] **Step 1: Write Vitest tests** for default query loading, source labels, environment variable rendering, and download/delete action calls.
- [ ] **Step 2: Run `pnpm vitest run src/views/apimgr/skillGeneration.test.js`; verify failures because the API module and view do not exist.
- [ ] **Step 3: Implement `skill.js` with the existing request wrapper and binary download response handling.
- [ ] **Step 4: Implement `SkillView.vue` with list/search/filter, detail drawer, file selector, environment variable table, download, and ADMIN-gated delete.
- [ ] **Step 5: Register `/skills` in the router and add the sidebar entry.
- [ ] **Step 6: Re-run the focused Vitest tests and `pnpm build`; verify no route or bundle errors.
- [ ] **Step 7: Commit** with `git add alert-web/src && git commit -m "feat: add Skill management page"`.

### Task 5: Integrate generation actions into debug and automation flows

**Files:**
- Modify: `alert-web/src/api/apimgr.js`
- Modify: `alert-web/src/api/automation.js`
- Modify: `alert-web/src/views/alert/AlertListView.vue`
- Modify: `alert-web/src/views/automation/AutomationTestView.vue`
- Modify: `alert-web/src/views/apimgr/skillGeneration.test.js`

**Interfaces:**
- Debug result state reads `executionId` and only shows generation for REST calls with a completed result.
- Automation report state reads `runData.id` and only shows generation when `runStatus !== 'RUNNING'`.

- [ ] **Step 1: Add failing UI tests** for REST-only debug visibility, automation-running disablement, and generation payload `{name, description, replace}`.
- [ ] **Step 2: Run the focused Vitest test and verify the new action assertions fail.
- [ ] **Step 3: Add API helpers and a shared small generation dialog pattern in each existing view, defaulting names from API/scenario names and descriptions from the flow.
- [ ] **Step 4: Add success notifications, duplicate-source confirmation, and navigation to `/skills` after generation.
- [ ] **Step 5: Ensure WebSocket and gRPC debug panels do not render the button; preserve existing polling and close behavior.
- [ ] **Step 6: Run focused Vitest tests and `pnpm build`.
- [ ] **Step 7: Commit** with `git add alert-web/src && git commit -m "feat: generate Skills from API flows"`.

### Task 6: Verify package behavior and regression safety

**Files:**
- Modify only if verification exposes a defect in the files above.
- Test: all backend tests, all frontend tests, generated fixture ZIP inspection.

- [ ] **Step 1: Run `mvn test` in `security-alert-platform`; record the full result and investigate any regression before claiming completion.
- [ ] **Step 2: Run `pnpm test --run` and `pnpm build` in `alert-web`.
- [ ] **Step 3: Generate one debug fixture and one automation fixture, unzip both, and verify the five required paths, executable script syntax, empty `.env.example` values, and absence of fixture secrets with a text search.
- [ ] **Step 4: Run the Skill folder validator against the generated package's `SKILL.md` metadata and correct any invalid frontmatter or naming.
- [ ] **Step 5: Run `git diff --check`, `git status --short`, and document any pre-existing unrelated worktree changes without modifying them.
- [ ] **Step 6: Commit any verification-only fix with a focused message, then report test commands and results.
