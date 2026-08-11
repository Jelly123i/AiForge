package com.sec.alert.apimgr.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sec.alert.apimgr.adapter.config.AdapterRegistry;
import com.sec.alert.apimgr.adapter.config.HttpApiExecutor;
import com.sec.alert.apimgr.entity.ApiCallLogEntity;
import com.sec.alert.apimgr.entity.ApiInterfaceEntity;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ApiExecutionServiceTest {
    @Test
    void returnsExecutionIdForCompletedRestCall() {
        ApiInterfaceService interfaceService = mock(ApiInterfaceService.class);
        ApiCallLogService logService = mock(ApiCallLogService.class);
        HttpApiExecutor httpApiExecutor = mock(HttpApiExecutor.class);
        ApiExecutionService service = new ApiExecutionService(interfaceService, logService,
                mock(AdapterRegistry.class), httpApiExecutor, new ObjectMapper());
        ApiInterfaceEntity api = activeApi();
        when(interfaceService.getDecrypted(1L)).thenReturn(api);
        when(httpApiExecutor.execute(eq(api), any())).thenReturn(httpResult(200, "{\"ok\":true}"));
        AtomicLong nextId = new AtomicLong(100L);
        doAnswer(invocation -> {
            ((ApiCallLogEntity) invocation.getArgument(0)).setId(nextId.getAndIncrement());
            return true;
        }).when(logService).save(any(ApiCallLogEntity.class));

        Map<String, Object> result = service.call(1L, Map.of("name", "value"));

        assertThat(result).containsEntry("executionId", 100L);
    }

    @Test
    void returnsSanitizedTraceWithAllExecutionDetails() {
        ApiInterfaceService interfaceService = mock(ApiInterfaceService.class);
        ApiCallLogService logService = mock(ApiCallLogService.class);
        HttpApiExecutor httpApiExecutor = mock(HttpApiExecutor.class);
        ApiExecutionService service = new ApiExecutionService(interfaceService, logService,
                mock(AdapterRegistry.class), httpApiExecutor, new ObjectMapper());
        ApiInterfaceEntity api = activeApi();
        AtomicReference<ApiCallLogEntity> savedLog = new AtomicReference<>();
        when(interfaceService.getDecrypted(1L)).thenReturn(api);
        when(httpApiExecutor.execute(eq(api), any())).thenReturn(new HttpApiExecutor.HttpResult(200, "{\"token\":\"response-secret\"}",
                Map.of("Authorization", List.of("Bearer response-secret")),
                Map.of("url", "https://example.test/api", "Authorization", "Bearer request-secret"),
                Map.of("password", "variable-secret", "requestId", "abc"),
                List.of(Map.of("name", "status", "passed", true)),
                List.of(Map.of("operation", "extract", "token", "operation-secret"))));
        doAnswer(invocation -> {
            ApiCallLogEntity log = invocation.getArgument(0);
            log.setId(101L);
            savedLog.set(log);
            return true;
        }).when(logService).save(any(ApiCallLogEntity.class));
        when(logService.getById(101L)).thenAnswer(invocation -> savedLog.get());

        service.call(1L, Map.of("__environment", "prod", "__cookies", "cookie-secret",
                "token", "param-secret", "name", "value"));
        Map<String, Object> trace = service.getExecutionTrace(101L);

        assertThat(trace).containsKeys("request", "response", "variables", "assertions", "operationResults", "status", "duration");
        assertThat(savedLog.get().getRequestParam()).doesNotContain("prod", "cookie-secret", "param-secret");
        assertThat(savedLog.get().getTraceJson()).doesNotContain("request-secret", "response-secret", "variable-secret", "operation-secret");
    }

    @Test
    void persistsTraceForUnsuccessfulHttpResponse() {
        ApiInterfaceService interfaceService = mock(ApiInterfaceService.class);
        ApiCallLogService logService = mock(ApiCallLogService.class);
        HttpApiExecutor httpApiExecutor = mock(HttpApiExecutor.class);
        ApiExecutionService service = new ApiExecutionService(interfaceService, logService,
                mock(AdapterRegistry.class), httpApiExecutor, new ObjectMapper());
        ApiInterfaceEntity api = activeApi();
        AtomicReference<ApiCallLogEntity> savedLog = new AtomicReference<>();
        when(interfaceService.getDecrypted(1L)).thenReturn(api);
        when(httpApiExecutor.execute(eq(api), any())).thenReturn(httpResult(503, "service unavailable"));
        doAnswer(invocation -> {
            ApiCallLogEntity log = invocation.getArgument(0);
            log.setId(102L);
            savedLog.set(log);
            return true;
        }).when(logService).save(any(ApiCallLogEntity.class));
        when(logService.getById(102L)).thenAnswer(invocation -> savedLog.get());

        Map<String, Object> result = service.call(1L, Map.of());
        Map<String, Object> trace = service.getExecutionTrace(102L);

        assertThat(result).containsEntry("successful", false).containsEntry("executionId", 102L);
        assertThat(trace).containsEntry("status", 503).containsKeys("request", "response", "variables", "assertions", "operationResults", "duration");
    }

    @Test
    void masksSensitiveNon2xxBodySetCookieAndSpacedValuesBeforePersistence() {
        ApiInterfaceService interfaceService = mock(ApiInterfaceService.class);
        ApiCallLogService logService = mock(ApiCallLogService.class);
        HttpApiExecutor httpApiExecutor = mock(HttpApiExecutor.class);
        ApiExecutionService service = new ApiExecutionService(interfaceService, logService,
                mock(AdapterRegistry.class), httpApiExecutor, new ObjectMapper());
        ApiInterfaceEntity api = activeApi();
        AtomicReference<ApiCallLogEntity> savedLog = new AtomicReference<>();
        when(interfaceService.getDecrypted(1L)).thenReturn(api);
        when(httpApiExecutor.execute(eq(api), any())).thenReturn(new HttpApiExecutor.HttpResult(401,
                "{\"password\":\"two words\",\"token\":\"body-token\"}",
                Map.of("Set-Cookie", List.of("session=cookie-secret")),
                Map.of("url", "https://example.test/api?secret=two words"),
                Map.of("diagnostic", "password=two words"), List.of(), List.of()));
        doAnswer(invocation -> {
            ApiCallLogEntity log = invocation.getArgument(0);
            log.setId(103L);
            savedLog.set(log);
            return true;
        }).when(logService).save(any(ApiCallLogEntity.class));

        service.call(1L, Map.of());

        assertThat(savedLog.get().getErrorMsg()).doesNotContain("two words", "body-token");
        assertThat(savedLog.get().getTraceJson())
                .doesNotContain("two words", "body-token", "cookie-secret")
                .contains("******");
    }

    @Test
    void masksSensitiveExceptionMessageBeforePersistence() {
        ApiInterfaceService interfaceService = mock(ApiInterfaceService.class);
        ApiCallLogService logService = mock(ApiCallLogService.class);
        HttpApiExecutor httpApiExecutor = mock(HttpApiExecutor.class);
        ApiExecutionService service = new ApiExecutionService(interfaceService, logService,
                mock(AdapterRegistry.class), httpApiExecutor, new ObjectMapper());
        ApiInterfaceEntity api = activeApi();
        AtomicReference<ApiCallLogEntity> savedLog = new AtomicReference<>();
        when(interfaceService.getDecrypted(1L)).thenReturn(api);
        when(httpApiExecutor.execute(eq(api), any())).thenThrow(new IllegalStateException("password=two words"));
        doAnswer(invocation -> {
            savedLog.set(invocation.getArgument(0));
            return true;
        }).when(logService).save(any(ApiCallLogEntity.class));

        assertThatThrownBy(() -> service.call(1L, Map.of())).isInstanceOf(IllegalStateException.class);

        assertThat(savedLog.get().getErrorMsg()).doesNotContain("two words").contains("******");
    }

    private ApiInterfaceEntity activeApi() {
        ApiInterfaceEntity api = new ApiInterfaceEntity();
        api.setId(1L);
        api.setStatus(1);
        return api;
    }

    private HttpApiExecutor.HttpResult httpResult(int status, String body) {
        return new HttpApiExecutor.HttpResult(status, body, Map.of("Content-Type", List.of("application/json")),
                Map.of("url", "https://example.test/api"), Map.of("requestId", "abc"),
                List.of(Map.of("name", "status", "passed", status < 300)),
                List.of(Map.of("operation", "extract", "value", "abc")));
    }
}
