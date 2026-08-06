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
import java.util.LinkedHashMap;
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
            saveLog(api, callType, writeJson(safeLogParams(params)), result.statusCode(), started,
                    result.successful() ? null : truncate(result.body()), operator);
            return Map.of(
                    "status", result.statusCode(),
                    "successful", result.successful(),
                    "costTime", (System.nanoTime() - started) / 1_000_000,
                    "headers", result.headers(),
                    "body", result.body(),
                    "request", result.request(),
                    "variables", result.variables(),
                    "assertions", result.assertions(),
                    "operationResults", result.operationResults()
            );
        } catch (Exception e) {
            saveLog(api, callType, writeJson(safeLogParams(params)), 500, started, truncate(e.getMessage()), operator);
            throw e;
        }
    }

    private void saveLog(ApiInterfaceEntity api, String type, String params, int status,
                         long started, String error) {
        saveLog(api, type, params, status, started, error, null);
    }

    private void saveLog(ApiInterfaceEntity api, String type, String params, int status,
                         long started, String error, String operator) {
        ApiCallLogEntity log = new ApiCallLogEntity();
        log.setApiId(api.getId());
        log.setCallType(type);
        log.setRequestParam(params);
        log.setResponseStatus(status);
        log.setCostTime((int) ((System.nanoTime() - started) / 1_000_000));
        log.setErrorMsg(error);
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        log.setOperator(operator != null ? operator : authentication == null ? "system" : authentication.getName());
        log.setCallTime(LocalDateTime.now());
        logService.save(log);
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

    private Map<String, Object> safeLogParams(Map<String, Object> params) {
        Map<String, Object> safe = new LinkedHashMap<>(params);
        safe.remove("__environment");
        safe.remove("__cookies");
        Object headersValue = safe.get("__headers");
        if (headersValue instanceof Map<?, ?> headers) {
            Map<String, Object> masked = new LinkedHashMap<>();
            headers.forEach((key, value) -> {
                String name = String.valueOf(key);
                boolean secret = name.equalsIgnoreCase("authorization")
                        || name.equalsIgnoreCase("cookie")
                        || name.toLowerCase().contains("token")
                        || name.toLowerCase().contains("key");
                masked.put(name, secret ? "******" : value);
            });
            safe.put("__headers", masked);
        }
        return safe;
    }
}
