package com.sec.alert.apimgr.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sec.alert.apimgr.entity.AutomationRunEntity;
import com.sec.alert.apimgr.entity.GeneratedSkillEntity;
import com.sec.alert.apimgr.mapper.GeneratedSkillMapper;
import com.sec.alert.core.common.BusinessException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SkillGenerationServiceTest {
    @Test
    void includesEntityUpdateTimeInSkillListSummary() {
        GeneratedSkillEntity entity = new GeneratedSkillEntity();
        entity.setId(7L);
        entity.setSkillName("Replay orders");
        entity.setProtocol("REST");
        entity.setSourceType("MANUAL_DEBUG");
        entity.setSourceId(9L);
        entity.setOperator("admin");
        entity.setUpdateTime(LocalDateTime.of(2026, 8, 11, 12, 30));
        GeneratedSkillMapper mapper = mock(GeneratedSkillMapper.class);
        when(mapper.selectPage(any(Page.class), any())).thenAnswer(invocation -> {
            Page<GeneratedSkillEntity> page = invocation.getArgument(0);
            page.setRecords(List.of(entity));
            page.setTotal(1);
            return page;
        });
        SkillGenerationService service = new SkillGenerationService(mock(ApiExecutionService.class),
                mock(AutomationRunService.class), new ObjectMapper(), new SkillSanitizer(), mapper);

        assertThat(service.pageSkills(1, 20, null, null).getList().getFirst().updateTime())
                .isEqualTo(LocalDateTime.of(2026, 8, 11, 12, 30));
    }

    @Test
    void generatesSanitizedFilesFromRestDebugTrace() {
        ApiExecutionService executionService = mock(ApiExecutionService.class);
        when(executionService.getExecutionTrace(71L)).thenReturn(debugTrace());
        SkillGenerationService service = new SkillGenerationService(executionService, mock(AutomationRunService.class),
                new ObjectMapper(), new SkillSanitizer());

        SkillGenerationService.GeneratedSkillPackage generated =
                service.generateFromDebug(71L, "Create item", "Replay the item API", "admin");

        assertThat(generated.name()).isEqualTo("Create item");
        assertThat(generated.sourceType()).isEqualTo("MANUAL_DEBUG");
        assertThat(generated.sourceId()).isEqualTo(71L);
        assertThat(generated.protocol()).isEqualTo("REST");
        assertThat(generated.files()).containsOnlyKeys(
                "SKILL.md", "agents/openai.yaml", "scripts/invoke.py", "references/api-flow.md", ".env.example");
        assertThat(generated.files().get(".env.example"))
                .contains("AUTHORIZATION=", "API_KEY=")
                .doesNotContain("debug-token", "query-secret", "session-secret", "response-token");
        assertThat(generated.files().get("SKILL.md"))
                .startsWith("---\nname: create-item\ndescription: \"Replay the item API\"\n---\n")
                .contains("# Create item");
        assertThat(generated.files().values()).noneMatch(content -> content.contains("debug-token")
                || content.contains("query-secret") || content.contains("session-secret") || content.contains("response-token"));
        assertThat(generated.files().get("scripts/invoke.py"))
                .contains("urllib.request", "os.environ", "def execute_request", "def check_assertions",
                        "\\\"operator\\\" : \\\"EQUALS\\\"", "\\\"expected\\\" : \\\"201\\\"", "raise SystemExit(1)");
    }

    @Test
    void generatesOrderedAutomationFilesWithAssertionsAndEmptyEnvironmentValues() throws Exception {
        AutomationRunService runService = mock(AutomationRunService.class);
        AutomationRunEntity run = new AutomationRunEntity();
        run.setId(88L);
        run.setRunStatus("FAILED");
        run.setReportJson(new ObjectMapper().writeValueAsString(Map.of("stepResults", List.of(
                step(1, "Create session", "https://api.example.test/session?secret=step-one-secret", "session-token", true),
                step(2, "Read profile", "https://api.example.test/profile?token=step-two-secret", "profile-token", false)
        ))));
        when(runService.getById(88L)).thenReturn(run);
        SkillGenerationService service = new SkillGenerationService(mock(ApiExecutionService.class), runService,
                new ObjectMapper(), new SkillSanitizer());

        SkillGenerationService.GeneratedSkillPackage generated =
                service.generateFromAutomation(88L, "Profile scenario", "Replay scenario", "admin");

        String flow = generated.files().get("references/api-flow.md");
        assertThat(generated.sourceType()).isEqualTo("AUTOMATION_RUN");
        assertThat(generated.files().keySet()).containsExactly(
                "SKILL.md", "agents/openai.yaml", "scripts/invoke.py", "references/api-flow.md", ".env.example");
        assertThat(flow.indexOf("Create session")).isLessThan(flow.indexOf("Read profile"));
        assertThat(flow).contains("assertions", "passed", "extract", "Failure details", "FAILED")
                .doesNotContain("step-one-secret", "step-two-secret", "session-token", "profile-token");
        assertThat(flow.substring(flow.indexOf("## Operations"))).contains("\"operation\" : \"extract\"");
        assertThat(flow.substring(flow.indexOf("## Assertions"))).contains("\"passed\" : false");
        assertThat(flow.substring(flow.indexOf("## Failure details"))).contains("\"stepName\" : \"Read profile\"");
        assertThat(generated.files().get(".env.example")).contains("SECRET=\n", "TOKEN=\n");
    }

    @Test
    void rejectsCompletedAutomationRunsWithoutReplayableSteps() throws Exception {
        AutomationRunService runService = mock(AutomationRunService.class);
        AutomationRunEntity run = new AutomationRunEntity();
        run.setId(99L);
        run.setRunStatus("FAILED");
        run.setReportJson(new ObjectMapper().writeValueAsString(Map.of("stepResults", List.of())));
        when(runService.getById(99L)).thenReturn(run);
        SkillGenerationService service = new SkillGenerationService(mock(ApiExecutionService.class), runService,
                new ObjectMapper(), new SkillSanitizer());

        assertThatThrownBy(() -> service.generateFromAutomation(99L, "Empty run", "", "admin"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("replayable REST steps");
    }

    @Test
    void preservesFailedHistoricalScriptTestsWithoutMakingThemReplayFailures() {
        ApiExecutionService executionService = mock(ApiExecutionService.class);
        Map<String, Object> trace = debugTrace();
        trace.put("assertions", List.of(Map.of("type", "SCRIPT_TEST", "name", "historical failure", "passed", false)));
        when(executionService.getExecutionTrace(72L)).thenReturn(trace);
        SkillGenerationService service = new SkillGenerationService(executionService, mock(AutomationRunService.class),
                new ObjectMapper(), new SkillSanitizer());

        String runner = service.generateFromDebug(72L, "Script result", "", "admin")
                .files().get("scripts/invoke.py");

        assertThat(runner).contains("\\\"type\\\" : \\\"SCRIPT_TEST\\\"", "\\\"passed\\\" : false",
                "assertion.get('expected') is None or", "return True");
        assertThat(runner).doesNotContain("return assertion.get('passed') is not False");
    }

    @Test
    void replaysOnlyAutomationStepsWithRequestUrlsWhileDocumentingPreCallFailures() throws Exception {
        AutomationRunService runService = mock(AutomationRunService.class);
        AutomationRunEntity run = new AutomationRunEntity();
        run.setId(100L);
        run.setRunStatus("FAILED");
        run.setReportJson(new ObjectMapper().writeValueAsString(Map.of("stepResults", List.of(
                step(1, "Replayable step", "https://api.example.test/ready", "token-one", true),
                noRequestStep()
        ))));
        when(runService.getById(100L)).thenReturn(run);
        SkillGenerationService service = new SkillGenerationService(mock(ApiExecutionService.class), runService,
                new ObjectMapper(), new SkillSanitizer());

        SkillGenerationService.GeneratedSkillPackage generated =
                service.generateFromAutomation(100L, "Mixed run", "", "admin");

        assertThat(generated.files().get("scripts/invoke.py"))
                .contains("https://api.example.test/ready")
                .doesNotContain("Pre-call failure", "\"request\" : null");
        assertThat(generated.files().get("references/api-flow.md"))
                .contains("Replayable step", "Pre-call failure", "connection refused");
    }

    @Test
    void rejectsMissingDebugSourceAndRunningAutomationRunBeforePersistence() {
        ApiExecutionService executionService = mock(ApiExecutionService.class);
        GeneratedSkillMapper mapper = mock(GeneratedSkillMapper.class);
        when(executionService.getExecutionTrace(404L)).thenThrow(new BusinessException(404, "Execution does not exist"));
        AutomationRunService runService = mock(AutomationRunService.class);
        AutomationRunEntity running = new AutomationRunEntity();
        running.setRunStatus("RUNNING");
        when(runService.getById(8L)).thenReturn(running);
        SkillGenerationService service = new SkillGenerationService(executionService, runService,
                new ObjectMapper(), new SkillSanitizer(), mapper);

        assertThatThrownBy(() -> service.generateAndSaveFromDebug(404L, "Replay", "", false, "admin"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("does not exist");
        assertThatThrownBy(() -> service.generateAndSaveFromAutomation(404L, "Replay", "", false, "admin"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("does not exist");
        assertThatThrownBy(() -> service.generateAndSaveFromAutomation(8L, "Replay", "", false, "admin"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("completed automation runs");
        verify(mapper, never()).insert(any(GeneratedSkillEntity.class));
    }

    @Test
    void rejectsDuplicateSourceUnlessReplacementWasRequested() {
        ApiExecutionService executionService = mock(ApiExecutionService.class);
        when(executionService.getExecutionTrace(71L)).thenReturn(debugTrace());
        GeneratedSkillMapper mapper = mock(GeneratedSkillMapper.class);
        GeneratedSkillEntity existing = new GeneratedSkillEntity();
        existing.setId(3L);
        when(mapper.selectOne(org.mockito.ArgumentMatchers.any())).thenReturn(existing);
        SkillGenerationService service = new SkillGenerationService(executionService, mock(AutomationRunService.class),
                new ObjectMapper(), new SkillSanitizer(), mapper);

        assertThatThrownBy(() -> service.generateAndSaveFromDebug(71L, "Replay", "", false, "admin"))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo(409));
        service.generateAndSaveFromDebug(71L, "Replacement", "", true, "admin");

        verify(mapper).updateById(existing);
        verify(mapper, never()).insert(any(GeneratedSkillEntity.class));
    }

    @Test
    void translatesConcurrentDuplicateInsertToConflict() {
        ApiExecutionService executionService = mock(ApiExecutionService.class);
        when(executionService.getExecutionTrace(71L)).thenReturn(debugTrace());
        GeneratedSkillMapper mapper = mock(GeneratedSkillMapper.class);
        doThrow(new org.springframework.dao.DuplicateKeyException("duplicate source"))
                .when(mapper).insert(any(GeneratedSkillEntity.class));
        SkillGenerationService service = new SkillGenerationService(executionService, mock(AutomationRunService.class),
                new ObjectMapper(), new SkillSanitizer(), mapper);

        assertThatThrownBy(() -> service.generateAndSaveFromDebug(71L, "Replay", "", false, "admin"))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo(409));
    }

    @Test
    void replacesConcurrentDuplicateWhenReplacementWasRequested() {
        ApiExecutionService executionService = mock(ApiExecutionService.class);
        when(executionService.getExecutionTrace(71L)).thenReturn(debugTrace());
        GeneratedSkillMapper mapper = mock(GeneratedSkillMapper.class);
        GeneratedSkillEntity existing = new GeneratedSkillEntity();
        existing.setId(3L);
        when(mapper.selectOne(org.mockito.ArgumentMatchers.any())).thenReturn(null, existing);
        doThrow(new org.springframework.dao.DuplicateKeyException("duplicate source"))
                .when(mapper).insert(any(GeneratedSkillEntity.class));
        SkillGenerationService service = new SkillGenerationService(executionService, mock(AutomationRunService.class),
                new ObjectMapper(), new SkillSanitizer(), mapper);

        service.generateAndSaveFromDebug(71L, "Replacement", "", true, "admin");

        verify(mapper).updateById(existing);
    }

    @Test
    void revivesSoftDeletedSourceInsteadOfInsertingAnotherSkill() {
        ApiExecutionService executionService = mock(ApiExecutionService.class);
        when(executionService.getExecutionTrace(71L)).thenReturn(debugTrace());
        GeneratedSkillMapper mapper = mock(GeneratedSkillMapper.class);
        GeneratedSkillEntity deleted = new GeneratedSkillEntity();
        deleted.setId(3L);
        deleted.setDeleted(1);
        when(mapper.selectBySourceIncludingDeleted("MANUAL_DEBUG", 71L)).thenReturn(deleted);
        when(mapper.revive(deleted)).thenReturn(1);
        SkillGenerationService service = new SkillGenerationService(executionService, mock(AutomationRunService.class),
                new ObjectMapper(), new SkillSanitizer(), mapper);

        service.generateAndSaveFromDebug(71L, "Rebuilt", "", false, "admin");

        verify(mapper).revive(deleted);
        verify(mapper, never()).insert(any(GeneratedSkillEntity.class));
    }

    @Test
    void schemaAndMigrationEnforceUniqueGeneratedSkillSource() throws Exception {
        assertThat(resourceText("db/schema.sql")).contains("idx_generated_skill_source ON sec_generated_skill(source_type, source_id)");
        assertThat(resourceText("db/mysql-schema.sql")).contains("KEY idx_generated_skill_source (source_type, source_id)");
        assertThat(resourceText("db/migration/V3__generated_skill_source_unique.sql"))
                .contains("Schema upgrade is performed by GeneratedSkillSchemaInitializer")
                .doesNotContain("ALTER TABLE", "CREATE TABLE");
    }

    @Test
    void archivesPersistedFilesInRequiredOrderWithoutSensitiveValues() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        GeneratedSkillEntity skill = new GeneratedSkillEntity();
        skill.setId(7L);
        skill.setSkillName("Replay orders");
        skill.setDescription("");
        skill.setSourceType("MANUAL_DEBUG");
        skill.setSourceId(71L);
        skill.setProtocol("REST");
        skill.setOperator("admin");
        Map<String, String> files = new LinkedHashMap<>();
        files.put("SKILL.md", "Authorization: Bearer real-token");
        files.put("agents/openai.yaml", "name: replay");
        files.put("scripts/invoke.py", "print('ok')");
        files.put("references/api-flow.md", "token=real-token");
        files.put(".env.example", "TOKEN=\n");
        skill.setFilesJson(objectMapper.writeValueAsString(files));
        skill.setEnvironmentVariablesJson("[\"TOKEN\"]");
        GeneratedSkillMapper mapper = mock(GeneratedSkillMapper.class);
        when(mapper.selectById(7L)).thenReturn(skill);
        SkillGenerationService service = new SkillGenerationService(mock(ApiExecutionService.class), mock(AutomationRunService.class),
                objectMapper, new SkillSanitizer(), mapper);

        SkillGenerationService.SkillArchive archive = service.archive(7L);

        assertThat(archive.fileName()).isEqualTo("Replay_orders.zip");
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(archive.content()))) {
            assertThat(input.getNextEntry().getName()).isEqualTo("SKILL.md");
            assertThat(new String(input.readAllBytes())).doesNotContain("real-token");
            assertThat(input.getNextEntry().getName()).isEqualTo("agents/openai.yaml");
            assertThat(input.getNextEntry().getName()).isEqualTo("scripts/invoke.py");
            assertThat(input.getNextEntry().getName()).isEqualTo("references/api-flow.md");
            assertThat(input.getNextEntry().getName()).isEqualTo(".env.example");
        }
    }

    private Map<String, Object> debugTrace() {
        Map<String, Object> trace = new LinkedHashMap<>();
        trace.put("request", Map.of(
                "method", "POST",
                "url", "https://api.example.test/items?api_key=query-secret",
                "headers", Map.of("Authorization", "Bearer debug-token"),
                "body", Map.of("name", "sample")
        ));
        trace.put("response", Map.of(
                "status", 201,
                "headers", Map.of("Set-Cookie", "sid=session-secret"),
                "body", Map.of("token", "response-token", "id", "item-1")
        ));
        trace.put("variables", Map.of("token", "response-token"));
        trace.put("assertions", List.of(Map.of(
                "source", "STATUS", "operator", "EQUALS", "expected", "201", "passed", true
        )));
        trace.put("operationResults", List.of(Map.of("operation", "extract", "token", "response-token")));
        trace.put("status", 201);
        return trace;
    }

    private static Map<String, Object> step(int sequence, String name, String url, String token, boolean passed) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sequence", sequence);
        result.put("stepName", name);
        result.put("request", Map.of("method", "GET", "url", url, "headers", Map.of("Authorization", "Bearer " + token)));
        result.put("assertions", List.of(Map.of("name", "status", "passed", passed)));
        result.put("operationResults", List.of(Map.of("operation", "extract", "variable", "sessionId")));
        result.put("status", passed ? "PASSED" : "FAILED");
        result.put("error", passed ? "" : "token=" + token);
        return result;
    }

    private static Map<String, Object> noRequestStep() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sequence", 2);
        result.put("stepName", "Pre-call failure");
        result.put("status", "FAILED");
        result.put("error", "connection refused");
        return result;
    }

    private String resourceText(String path) throws Exception {
        try (InputStream input = getClass().getClassLoader().getResourceAsStream(path)) {
            assertThat(input).as(path).isNotNull();
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
