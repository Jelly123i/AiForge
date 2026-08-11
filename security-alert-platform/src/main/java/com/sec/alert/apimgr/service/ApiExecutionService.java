package com.sec.alert.apimgr.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sec.alert.apimgr.adapter.config.AdapterRegistry;
import com.sec.alert.apimgr.adapter.config.HttpApiExecutor;
import com.sec.alert.apimgr.entity.ApiCallLogEntity;
import com.sec.alert.apimgr.entity.ApiInterfaceEntity;
import com.sec.alert.core.common.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class ApiExecutionService {
    private final ApiInterfaceService interfaceService;
    private final ApiCallLogService logService;
    private final AdapterRegistry adapterRegistry;
    private final HttpApiExecutor httpApiExecutor;
    private final ObjectMapper objectMapper;

    public boolean test(Long id) {
        ApiInterfaceEntity api = interfaceService.getDecrypted(id);
        long started = System.nanoTime();
        try {
            boolean connected = adapterRegistry.resolve(api).testConnect(api);
            saveLog(api, "MANUAL", "{}", connected ? 200 : 502, started,
                    connected ? null : "连通性测试失败");
            return connected;
        } catch (Exception e) {
            saveLog(api, "MANUAL", "{}", 500, started, e.getMessage());
            throw e;
        }
    }

    public Map<String, Object> call(Long id, Map<String, Object> params) {
        return call(id, params, "MANUAL", null);
    }

    public Map<String, Object> callAutomation(Long id, Map<String, Object> params, String operator) {
        return call(id, params, "AUTOMATION", operator);
    }

    private Map<String, Object> call(Long id, Map<String, Object> params, String callType, String operator) {
        ApiInterfaceEntity api = interfaceService.getDecrypted(id);
        if (api.getStatus() == null || api.getStatus() != 1) {
            throw new BusinessException(400, "API 接口已禁用");
        }
        long started = System.nanoTime();
        try {
            HttpApiExecutor.HttpResult result = httpApiExecutor.execute(api, params);
            int duration = (int) ((System.nanoTime() - started) / 1_000_000);
            ApiCallLogEntity log = saveLog(api, callType, writeJson(safeLogParams(params)), result.statusCode(), duration,
                    result.successful() ? null : safeText(result.body()), operator,
                    writeJson(executionTrace(result, duration)));
            return Map.of(
                    "executionId", log.getId(),
                    "status", result.statusCode(),
                    "successful", result.successful(),
                    "costTime", duration,
                    "headers", result.headers(),
                    "body", result.body(),
                    "request", result.request(),
                    "variables", result.variables(),
                    "assertions", result.assertions(),
                    "operationResults", result.operationResults()
            );
        } catch (Exception e) {
            saveLog(api, callType, writeJson(safeLogParams(params)), 500, started, safeText(e.getMessage()), operator);
            throw e;
        }
    }

    private void saveLog(ApiInterfaceEntity api, String type, String params, int status,
                         long started, String error) {
        saveLog(api, type, params, status, started, error, null);
    }

    private ApiCallLogEntity saveLog(ApiInterfaceEntity api, String type, String params, int status,
                         long started, String error, String operator) {
        return saveLog(api, type, params, status, (int) ((System.nanoTime() - started) / 1_000_000), error, operator, null);
    }

    private ApiCallLogEntity saveLog(ApiInterfaceEntity api, String type, String params, int status,
                         int costTime, String error, String operator, String traceJson) {
        ApiCallLogEntity log = new ApiCallLogEntity();
        log.setApiId(api.getId());
        log.setCallType(type);
        log.setRequestParam(params);
        log.setResponseStatus(status);
        log.setCostTime(costTime);
        log.setErrorMsg(error);
        log.setTraceJson(traceJson);
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        log.setOperator(operator != null ? operator : authentication == null ? "system" : authentication.getName());
        log.setCallTime(LocalDateTime.now());
        logService.save(log);
        return log;
    }

    public Map<String, Object> getExecutionTrace(Long executionId) {
        ApiCallLogEntity log = logService.getById(executionId);
        if (log == null || log.getTraceJson() == null || log.getTraceJson().isBlank()) {
            throw new BusinessException(404, "执行记录不存在或不包含 REST 调用轨迹");
        }
        try {
            Map<String, Object> trace = objectMapper.readValue(log.getTraceJson(), Map.class);
            return sanitizeMap(trace);
        } catch (Exception e) {
            throw new BusinessException(404, "执行记录不存在或不包含 REST 调用轨迹");
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ignored) {
            return "{}";
        }
    }

    private String truncate(String text) {
        if (text == null || text.length() <= 500) return text;
        return text.substring(0, 500);
    }

    private String safeText(String text) {
        return truncate((String) sanitize(text));
    }

    private Map<String, Object> safeLogParams(Map<String, Object> params) {
        return sanitizeMap(params);
    }

    private Map<String, Object> executionTrace(HttpApiExecutor.HttpResult result, int duration) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("status", result.statusCode());
        response.put("headers", sanitize(result.headers()));
        response.put("body", sanitize(result.body()));
        Map<String, Object> trace = new LinkedHashMap<>();
        trace.put("request", sanitize(result.request()));
        trace.put("response", response);
        trace.put("variables", sanitize(result.variables()));
        trace.put("assertions", sanitize(result.assertions()));
        trace.put("operationResults", sanitize(result.operationResults()));
        trace.put("status", result.statusCode());
        trace.put("duration", duration);
        return trace;
    }

    private Map<String, Object> sanitizeMap(Map<?, ?> value) {
        Map<String, Object> sanitized = new LinkedHashMap<>();
        if (value == null) return sanitized;
        value.forEach((key, item) -> {
            String name = String.valueOf(key);
            if (name.equalsIgnoreCase("__environment") || name.equalsIgnoreCase("__cookies")) return;
            sanitized.put(name, isSensitive(name) ? "******" : sanitize(item));
        });
        return sanitized;
    }

    private Object sanitize(Object value) {
        if (value instanceof Map<?, ?> map) return sanitizeMap(map);
        if (value instanceof Collection<?> collection) {
            List<Object> sanitized = new ArrayList<>();
            collection.forEach(item -> sanitized.add(sanitize(item)));
            return sanitized;
        }
        if (value instanceof String text) {
            return text.replaceAll("(?i)([\\\"']?(?:authorization|cookie|token|key|secret|password)[\\\"']?\\s*[=:]\\s*)(?:\\\"(?:\\\\.|[^\\\"\\\\])*\\\"|'(?:\\\\.|[^'\\\\])*'|[^,;}&\\r\\n]*)", "$1******");
        }
        return value;
    }

    private boolean isSensitive(String name) {
        String normalized = name.toLowerCase();
        return normalized.equals("authorization") || normalized.contains("cookie")
                || normalized.contains("token") || normalized.contains("key")
                || normalized.contains("secret") || normalized.contains("password");
    }
}
