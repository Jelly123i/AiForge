package com.sec.alert.apimgr.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sec.alert.apimgr.entity.AutomationRunEntity;
import com.sec.alert.core.common.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SkillGenerationServiceTest {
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
        assertThat(generated.files().values()).noneMatch(content -> content.contains("debug-token")
                || content.contains("query-secret") || content.contains("session-secret") || content.contains("response-token"));
        assertThat(generated.files().get("scripts/invoke.py"))
                .contains("urllib.request", "os.environ", "def execute_request", "def check_assertions",
                        "\"operator\" : \"EQUALS\"", "\"expected\" : \"201\"", "raise SystemExit(1)");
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

        assertThat(runner).contains("\"type\" : \"SCRIPT_TEST\"", "\"passed\" : false",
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
}
