# Debug Config Sync Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Persist the current HTTP debug configuration into the matching resource API only when the user clicks Save, without overwriting unrelated API metadata.

**Architecture:** Keep the existing `PUT /api/v1/apimgr/interface/{id}` endpoint. Make its service update path merge omitted fields from the current entity, while leaving masked or omitted authentication secrets unchanged; then make the debug page submit only the fields it owns. The existing `requestParams` JSON remains the storage envelope for detailed debug configuration.

**Tech Stack:** Vue 3, Vitest, Spring Boot 3, MyBatis-Plus, JUnit 5, Mockito, AssertJ

## Global Constraints

- Save is triggered only by the explicit Save button; Send never persists configuration.
- Saving does not require a successful API invocation.
- Preserve API name, code, application, vendor, product type, response mapping, rate limit, timeout, and status when the debug page saves.
- Persist method, URL, structured request data, authentication, operations, assertions, settings, selected environment ID, and request cases.
- Keep existing encrypted authentication data when the debug page submits `******` or omits `authConfig`.
- Do not modify unrelated existing worktree changes.

---

### Task 1: Support safe partial updates in the existing API update service

**Files:**
- Modify: `security-alert-platform/src/main/java/com/sec/alert/apimgr/service/ApiInterfaceService.java`
- Test: `security-alert-platform/src/test/java/com/sec/alert/apimgr/service/ApiInterfaceServiceTest.java`

**Interfaces:**
- Consumes: `ApiInterfaceService.update(Long id, ApiInterfaceEntity entity)` and the existing `PUT /api/v1/apimgr/interface/{id}` controller route.
- Produces: the same public method and route, now accepting omitted fields without erasing or defaulting persisted metadata.

- [ ] **Step 1: Write the failing partial-update test**

Create a Mockito-based service test that stubs `ApiInterfaceMapper.selectById`, `selectCount`, and `updateById`, plus application validation. Submit an entity containing only `requestMethod`, `requestUrl`, `requestParams`, `authType`, and masked `authConfig`. Capture the updated entity and assert that existing identity/metadata fields remain unchanged while the debug fields contain the new values and `authConfig` is `null` so MyBatis leaves the ciphertext untouched.

```java
service.update(1L, debugConfig);

verify(mapper).updateById(entityCaptor.capture());
ApiInterfaceEntity saved = entityCaptor.getValue();
assertThat(saved.getApiName()).isEqualTo("List alerts");
assertThat(saved.getApplicationId()).isEqualTo(9L);
assertThat(saved.getRequestUrl()).isEqualTo("/alerts/search");
assertThat(saved.getRequestParams()).isEqualTo("{\"__query\":{\"level\":\"high\"}}");
assertThat(saved.getAuthConfig()).isNull();
```

- [ ] **Step 2: Run the focused backend test and verify RED**

Run: `mvn -Dtest=ApiInterfaceServiceTest test`

Expected: FAIL because omitted metadata is currently passed to validation/update as `null`.

- [ ] **Step 3: Merge omitted update fields from the current entity**

In `update`, load the current entity once, fail with 404 when absent, and copy each omitted non-secret field from it before validation/default handling. Treat `authConfig` separately: `null` and `******` mean “do not update secret”; any other value is encrypted and updated. Preserve explicit empty strings because they represent deliberate clearing from the resource editor.

```java
ApiInterfaceEntity existing = getById(id);
if (existing == null) throw new BusinessException(404, "API 接口不存在");
entity.setId(id);
mergeMissingFields(entity, existing);
// validate, apply defaults, then handle authConfig without re-encrypting existing ciphertext
```

- [ ] **Step 4: Run the focused backend test and verify GREEN**

Run: `mvn -Dtest=ApiInterfaceServiceTest test`

Expected: PASS.

- [ ] **Step 5: Commit the backend behavior**

```bash
git add security-alert-platform/src/main/java/com/sec/alert/apimgr/service/ApiInterfaceService.java security-alert-platform/src/test/java/com/sec/alert/apimgr/service/ApiInterfaceServiceTest.java
git commit -m "fix: preserve api metadata on debug config save"
```

### Task 2: Submit only debug-owned fields from the Save button

**Files:**
- Modify: `alert-web/src/views/alert/AlertListView.vue`
- Test: `alert-web/src/views/alert/debugConfigSave.test.js`

**Interfaces:**
- Consumes: `updateApi(id, payload)` from `alert-web/src/api/apimgr.js` and `buildRequestConfig({ includeCases: true })` inside the debug view.
- Produces: a Save-button payload containing only `requestMethod`, `requestUrl`, `requestParams`, `authType`, and `authConfig`.

- [ ] **Step 1: Write the failing frontend save tests**

Mount `AlertListView`, provide one API through `getApis`, edit the URL and representative request configuration, click Save, and assert the update call excludes unrelated metadata while including serialized debug configuration. Add a rejection case proving the dirty marker remains when `updateApi` rejects.

```js
expect(mocks.updateApi).toHaveBeenCalledWith('1', expect.objectContaining({
  requestMethod: 'POST',
  requestUrl: '/alerts/search',
  authType: 'NONE',
  authConfig: '{}'
}))
expect(mocks.updateApi.mock.calls[0][1]).not.toHaveProperty('apiName')
expect(JSON.parse(mocks.updateApi.mock.calls[0][1].requestParams)).toMatchObject({
  __method: 'POST',
  __url: '/alerts/search'
})
```

- [ ] **Step 2: Run the focused frontend test and verify RED**

Run: `npm test -- --run src/views/alert/debugConfigSave.test.js`

Expected: FAIL because the current implementation spreads the entire selected API into the update payload.

- [ ] **Step 3: Build the minimal explicit save payload**

Change `saveRequestConfig` so `updateApi` receives only the five debug-owned top-level fields. Keep the existing detailed `requestParams` serialization, local cache update, dirty-state reset, audit entry, and error handling.

```js
await updateApi(selectedApi.value.id, {
  requestMethod: requestMethodDraft.value,
  requestUrl: requestUrlDraft.value,
  authType,
  requestParams,
  authConfig
})
```

- [ ] **Step 4: Run the focused frontend test and verify GREEN**

Run: `npm test -- --run src/views/alert/debugConfigSave.test.js`

Expected: PASS.

- [ ] **Step 5: Run relevant frontend and backend regression tests**

Run: `npm test -- --run src/views/alert/debugConfigSave.test.js src/views/apimgr/skillGenerationActions.test.js`

Run: `mvn -Dtest=ApiInterfaceServiceTest,ApiExecutionServiceTest test`

Expected: all selected tests PASS with no new warnings or errors.

- [ ] **Step 6: Commit the frontend behavior**

```bash
git add alert-web/src/views/alert/AlertListView.vue alert-web/src/views/alert/debugConfigSave.test.js
git commit -m "feat: sync saved debug config to resource api"
```

