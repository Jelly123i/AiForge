package com.sec.alert.apimgr.controller;

import com.sec.alert.apimgr.entity.AutomationRunEntity;
import com.sec.alert.apimgr.entity.AutomationScenarioEntity;
import com.sec.alert.apimgr.service.AutomationScenarioService;
import com.sec.alert.core.common.PageResult;
import com.sec.alert.core.common.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/apimgr/automation")
@RequiredArgsConstructor
public class AutomationTestController {
    private final AutomationScenarioService scenarioService;

    @GetMapping("/scenarios")
    public Result<PageResult<AutomationScenarioEntity>> scenarios(
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "20") long pageSize,
            @RequestParam(required = false) String keyword) {
        return Result.success(scenarioService.pageScenarios(pageNum, pageSize, keyword));
    }

    @GetMapping("/scenarios/{id}")
    public Result<AutomationScenarioEntity> scenario(@PathVariable Long id) {
        return Result.success(scenarioService.detail(id));
    }

    @PostMapping("/scenarios")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Long> create(@RequestBody AutomationScenarioEntity entity) {
        return Result.success(scenarioService.createScenario(entity));
    }

    @PutMapping("/scenarios/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> update(@PathVariable Long id, @RequestBody AutomationScenarioEntity entity) {
        scenarioService.updateScenario(id, entity);
        return Result.success();
    }

    @DeleteMapping("/scenarios/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> delete(@PathVariable Long id) {
        scenarioService.deleteScenario(id);
        return Result.success();
    }

    @PostMapping("/scenarios/{id}/runs")
    public Result<Long> run(@PathVariable Long id) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        String operator = authentication == null ? "system" : authentication.getName();
        return Result.success(scenarioService.startRun(id, operator));
    }

    @GetMapping("/runs")
    public Result<PageResult<AutomationRunEntity>> runs(
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "20") long pageSize,
            @RequestParam(required = false) Long scenarioId) {
        return Result.success(scenarioService.pageRuns(pageNum, pageSize, scenarioId));
    }

    @GetMapping("/runs/{id}")
    public Result<AutomationRunEntity> runDetail(@PathVariable Long id) {
        return Result.success(scenarioService.runDetail(id));
    }

    @GetMapping("/statistics")
    public Result<Map<String, Object>> statistics() {
        return Result.success(scenarioService.statistics());
    }
}
