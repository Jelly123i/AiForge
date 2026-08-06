package com.sec.alert.apimgr.controller;

import com.sec.alert.apimgr.entity.ApiEnvironmentEntity;
import com.sec.alert.apimgr.service.ApiEnvironmentService;
import com.sec.alert.core.common.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/apimgr/environment")
@RequiredArgsConstructor
public class ApiEnvironmentController {
    private final ApiEnvironmentService environmentService;

    @GetMapping
    public Result<List<ApiEnvironmentEntity>> list(@RequestParam Long applicationId) {
        return Result.success(environmentService.listByApplication(applicationId));
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Long> create(@RequestBody ApiEnvironmentEntity environment) {
        return Result.success(environmentService.create(environment));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> update(@PathVariable Long id, @RequestBody ApiEnvironmentEntity environment) {
        environmentService.update(id, environment);
        return Result.success();
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> delete(@PathVariable Long id) {
        environmentService.deleteEnvironment(id);
        return Result.success();
    }
}
