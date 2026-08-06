package com.sec.alert.admin.controller;

import com.sec.alert.admin.entity.SystemPolicyEntity;
import com.sec.alert.admin.service.SystemPolicyService;
import com.sec.alert.core.common.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/system/policy")
@RequiredArgsConstructor
public class SystemPolicyController {
    private final SystemPolicyService policyService;

    @GetMapping
    public Result<SystemPolicyEntity> get() {
        return Result.success(policyService.getPolicy());
    }

    @PutMapping
    @PreAuthorize("hasRole('ADMIN')")
    public Result<SystemPolicyEntity> update(@RequestBody SystemPolicyEntity policy) {
        return Result.success(policyService.updatePolicy(policy));
    }
}
