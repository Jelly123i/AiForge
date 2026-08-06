package com.sec.alert.apimgr.controller;

import com.sec.alert.apimgr.service.ApiGrpcDebugService;
import com.sec.alert.apimgr.service.ApiProtocolDebugService;
import com.sec.alert.core.common.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/apimgr/debug")
@RequiredArgsConstructor
public class ApiProtocolDebugController {
    private final ApiProtocolDebugService protocolDebugService;
    private final ApiGrpcDebugService grpcDebugService;

    @PostMapping("/websocket/connect")
    public Result<Map<String, Object>> connectWebSocket(@RequestBody Map<String, Object> request) {
        return Result.success(protocolDebugService.connectWebSocket(request));
    }

    @PostMapping("/websocket/{sessionId}/send")
    public Result<Map<String, Object>> sendWebSocket(
            @PathVariable String sessionId, @RequestBody Map<String, Object> request) {
        return Result.success(protocolDebugService.sendWebSocket(sessionId, request));
    }

    @GetMapping("/websocket/{sessionId}/messages")
    public Result<Map<String, Object>> webSocketMessages(
            @PathVariable String sessionId,
            @RequestParam(defaultValue = "0") long after) {
        return Result.success(protocolDebugService.webSocketMessages(sessionId, after));
    }

    @DeleteMapping("/websocket/{sessionId}")
    public Result<Void> closeWebSocket(@PathVariable String sessionId) {
        protocolDebugService.closeWebSocket(sessionId);
        return Result.success();
    }

    @PostMapping("/grpc/invoke")
    public Result<Map<String, Object>> invokeGrpc(@RequestBody Map<String, Object> request) {
        return Result.success(grpcDebugService.invoke(request));
    }
}
