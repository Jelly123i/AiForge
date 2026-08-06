package com.sec.alert.admin.controller;

import com.sec.alert.admin.entity.SysRoleEntity;
import com.sec.alert.admin.service.SysRoleService;
import com.sec.alert.core.common.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/v1/system/role")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class RoleController {
    private final SysRoleService roleService;

    @GetMapping("/list")
    public Result<List<SysRoleEntity>> list() {
        return Result.success(roleService.list());
    }

    @PostMapping
    public Result<Long> create(@RequestBody SysRoleEntity role) {
        roleService.save(role);
        return Result.success(role.getId());
    }

    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable Long id, @RequestBody SysRoleEntity role) {
        role.setId(id);
        roleService.updateById(role);
        return Result.success();
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        roleService.removeById(id);
        return Result.success();
    }
}
