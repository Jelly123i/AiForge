package com.sec.alert.apimgr.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sec.alert.apimgr.entity.AutomationScenarioEntity;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AutomationScenarioRunnerTest {
    private final ApiExecutionService executionService = mock(ApiExecutionService.class);
    private final ApiEnvironmentService environmentService = mock(ApiEnvironmentService.class);
    private final AutomationScenarioRunner runner =
            new AutomationScenarioRunner(executionService, environmentService, new ObjectMapper());

    @Test
    void shouldPassExtractedVariablesToFollowingStep() {
        AutomationScenarioEntity scenario = new AutomationScenarioEntity();
        scenario.setScenarioName("变量传递场景");
        scenario.setStepsJson("""
                [
                  {"id":"step-1","apiId":"1","name":"获取令牌","enabled":true},
                  {"id":"step-2","apiId":"2","name":"查询资源","enabled":true}
                ]
                """);
        when(executionService.callAutomation(eq(1L), any(), eq("admin"))).thenReturn(Map.of(
                "status", 200,
                "successful", true,
                "body", "{}",
                "headers", Map.of(),
                "request", Map.of(),
                "variables", Map.of("accessToken", "token-value"),
                "assertions", List.of(Map.of("passed", true)),
                "operationResults", List.of(),
                "costTime", 10
        ));
        when(executionService.callAutomation(eq(2L), any(), eq("admin"))).thenAnswer(invocation -> {
            Map<String, Object> params = invocation.getArgument(1);
            assertThat(params).containsKey("__variables");
            assertThat(params.get("__variables"))
                    .isInstanceOfSatisfying(Map.class,
                            variables -> assertThat(variables.get("accessToken")).isEqualTo("token-value"));
            return Map.of(
                    "status", 200,
                    "successful", true,
                    "body", "{}",
                    "headers", Map.of(),
                    "request", Map.of(),
                    "variables", Map.of("accessToken", "token-value"),
                    "assertions", List.of(Map.of("passed", true)),
                    "operationResults", List.of(),
                    "costTime", 8
            );
        });

        List<AutomationScenarioRunner.RunSnapshot> snapshots = new ArrayList<>();
        AutomationScenarioRunner.RunReport report = runner.run(scenario, "admin", snapshots::add);

        assertThat(report.status()).isEqualTo("PASSED");
        assertThat(report.passedSteps()).isEqualTo(2);
        assertThat(report.failedSteps()).isZero();
        assertThat(snapshots).hasSize(2);
        assertThat(snapshots.get(1).progress()).isEqualTo(100);
    }
}
