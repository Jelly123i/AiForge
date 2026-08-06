package com.sec.alert.admin.controller;

import com.sec.alert.admin.service.AiProductIntegrationService;
import com.sec.alert.core.common.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/system/maintenance/ai-integration")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AiProductIntegrationController {
    private final AiProductIntegrationService integrationService;

    @GetMapping
    public Result<Map<String, Object>> config() {
        return Result.success(integrationService.publicConfig());
    }

    @PutMapping
    public Result<Map<String, Object>> save(@RequestBody Map<String, Object> config) {
        return Result.success(integrationService.saveConfig(config));
    }

    @PostMapping("/test")
    public Result<Map<String, Object>> test() {
        return Result.success(integrationService.testConnection());
    }
}
