package com.sec.alert.resource.controller;

import com.sec.alert.core.common.PageResult;
import com.sec.alert.core.common.Result;
import com.sec.alert.resource.entity.ResourceApplicationEntity;
import com.sec.alert.resource.service.ResourceApplicationService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/resources/applications")
@RequiredArgsConstructor
public class ResourceApplicationController {
    private final ResourceApplicationService applicationService;

    @GetMapping
    public Result<PageResult<ResourceApplicationEntity>> list(
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "20") long pageSize,
            @RequestParam(required = false) String keyword) {
        return Result.success(applicationService.pageApplications(pageNum, pageSize, keyword));
    }

    @GetMapping("/{id}")
    public Result<ResourceApplicationEntity> detail(@PathVariable Long id) {
        return Result.success(applicationService.getById(id));
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Long> create(@RequestBody ResourceApplicationEntity entity) {
        return Result.success(applicationService.createApplication(entity));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> update(@PathVariable Long id, @RequestBody ResourceApplicationEntity entity) {
        applicationService.updateApplication(id, entity);
        return Result.success();
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> delete(@PathVariable Long id) {
        applicationService.deleteApplication(id);
        return Result.success();
    }
}
