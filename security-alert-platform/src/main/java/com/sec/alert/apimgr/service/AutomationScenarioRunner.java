package com.sec.alert.apimgr.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sec.alert.apimgr.entity.ApiEnvironmentEntity;
import com.sec.alert.apimgr.entity.AutomationScenarioEntity;
import com.sec.alert.core.common.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

@Component
@RequiredArgsConstructor
public class AutomationScenarioRunner {
    private final ApiExecutionService executionService;
    private final ApiEnvironmentService environmentService;
    private final ObjectMapper objectMapper;

    public RunReport run(AutomationScenarioEntity scenario, String operator, Consumer<RunSnapshot> listener) {
        List<Map<String, Object>> steps = readSteps(scenario.getStepsJson()).stream()
                .filter(step -> !Boolean.FALSE.equals(step.get("enabled")))
                .toList();
        if (steps.isEmpty()) throw new BusinessException(400, "测试场景没有可执行步骤");

        Map<String, Object> variables = new LinkedHashMap<>();
        Map<String, Object> environment = readEnvironment(scenario.getEnvironmentId());
        List<Map<String, Object>> results = new ArrayList<>();
        int passed = 0;
        int failed = 0;
        long started = System.nanoTime();
        for (int index = 0; index < steps.size(); index++) {
            Map<String, Object> step = steps.get(index);
            sleep(step.get("delayMs"));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("stepId", step.getOrDefault("id", String.valueOf(index + 1)));
            result.put("stepName", step.getOrDefault("name", "步骤 " + (index + 1)));
            result.put("apiId", String.valueOf(step.get("apiId")));
            result.put("sequence", index + 1);
            long stepStarted = System.nanoTime();
            boolean success;
            try {
                Long apiId = Long.parseLong(String.valueOf(step.get("apiId")));
                Map<String, Object> params = readMap(step.get("requestConfig"));
                if (!environment.isEmpty()) params.put("__environment", environment);
                if (!variables.isEmpty()) params.put("__variables", new LinkedHashMap<>(variables));
                Map<String, Object> response = executionService.callAutomation(apiId, params, operator);
                result.putAll(response);
                result.put("httpStatus", response.get("status"));
                variables.putAll(asMap(response.get("variables")));
                success = Boolean.TRUE.equals(response.get("successful"))
                        && assertionsPassed(response.get("assertions"));
                result.put("status", success ? "PASSED" : "FAILED");
                result.put("passed", success);
            } catch (Exception exception) {
                success = false;
                result.put("status", "FAILED");
                result.put("passed", false);
                result.put("error", rootMessage(exception));
            }
            result.put("durationMs", (System.nanoTime() - stepStarted) / 1_000_000);
            if (success) passed++; else failed++;
            results.add(result);
            int progress = (int) Math.round((index + 1) * 100.0 / steps.size());
            listener.accept(new RunSnapshot(index + 1, steps.size(), progress, passed, failed,
                    new ArrayList<>(results)));
            if (!success && Boolean.TRUE.equals(step.get("stopOnFailure"))) break;
        }
        long duration = (System.nanoTime() - started) / 1_000_000;
        String status = failed == 0 && results.size() == steps.size() ? "PASSED" : "FAILED";
        return new RunReport(status, steps.size(), passed, failed, duration, results, variables);
    }

    private List<Map<String, Object>> readSteps(String value) {
        if (!StringUtils.hasText(value)) return List.of();
        try {
            return objectMapper.readValue(value, new TypeReference<>() {});
        } catch (Exception exception) {
            throw new BusinessException(400, "测试步骤配置格式不正确");
        }
    }

    private Map<String, Object> readEnvironment(Long environmentId) {
        ApiEnvironmentEntity entity = environmentService.getDecrypted(environmentId);
        if (entity == null) return Map.of();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("baseUrl", entity.getBaseUrl());
        result.put("variables", readMap(entity.getVariables()));
        return result;
    }

    private Map<String, Object> readMap(Object value) {
        if (value instanceof Map<?, ?> map) return asMap(map);
        if (value == null || !StringUtils.hasText(String.valueOf(value))) return new LinkedHashMap<>();
        try {
            return objectMapper.readValue(String.valueOf(value), new TypeReference<>() {});
        } catch (Exception exception) {
            throw new BusinessException(400, "步骤请求配置格式不正确");
        }
    }

    private Map<String, Object> asMap(Object value) {
        if (!(value instanceof Map<?, ?> map)) return new LinkedHashMap<>();
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((key, item) -> result.put(String.valueOf(key), item));
        return result;
    }

    private boolean assertionsPassed(Object value) {
        if (!(value instanceof List<?> assertions)) return true;
        return assertions.stream()
                .filter(Map.class::isInstance)
                .map(Map.class::cast)
                .allMatch(assertion -> !Boolean.FALSE.equals(assertion.get("passed")));
    }

    private void sleep(Object value) {
        if (value == null) return;
        try {
            long delay = Math.max(0, Math.min(30_000, Long.parseLong(String.valueOf(value))));
            if (delay > 0) Thread.sleep(delay);
        } catch (NumberFormatException ignored) {
            throw new BusinessException(400, "步骤等待时间格式不正确");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new BusinessException("自动化测试已中断");
        }
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) current = current.getCause();
        return current.getMessage() == null ? "接口执行失败" : current.getMessage();
    }

    public record RunSnapshot(int currentStep, int totalSteps, int progress, int passedSteps,
                              int failedSteps, List<Map<String, Object>> stepResults) {
    }

    public record RunReport(String status, int totalSteps, int passedSteps, int failedSteps,
                            long durationMs, List<Map<String, Object>> stepResults,
                            Map<String, Object> variables) {
    }
}
