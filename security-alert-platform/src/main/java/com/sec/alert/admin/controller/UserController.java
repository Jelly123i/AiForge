package com.sec.alert.admin.controller;

import com.sec.alert.admin.entity.SysUserEntity;
import com.sec.alert.admin.service.SysUserService;
import com.sec.alert.core.common.PageResult;
import com.sec.alert.core.common.Result;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/system/user")
@RequiredArgsConstructor
public class UserController {
    private final SysUserService userService;

    @GetMapping("/list")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<PageResult<SysUserEntity>> list(@RequestParam(defaultValue = "1") long pageNum,
                                                  @RequestParam(defaultValue = "20") long pageSize,
                                                  @RequestParam(required = false) String keyword) {
        return Result.success(userService.pageUsers(pageNum, pageSize, keyword));
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Long> create(@RequestBody SysUserEntity user) {
        return Result.success(userService.createUser(user));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> update(@PathVariable Long id, @RequestBody SysUserEntity user) {
        user.setId(id);
        user.setPassword(null);
        userService.updateById(user);
        return Result.success();
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> delete(@PathVariable Long id) {
        userService.removeById(id);
        return Result.success();
    }

    @PutMapping("/{id}/password")
    public Result<Void> password(@PathVariable Long id, @Valid @RequestBody PasswordRequest request) {
        userService.updatePassword(id, request.oldPassword, request.newPassword);
        return Result.success();
    }

    @PutMapping("/password")
    public Result<Void> currentUserPassword(Authentication authentication,
                                            @Valid @RequestBody PasswordRequest request) {
        userService.updatePassword(authentication.getName(), request.oldPassword, request.newPassword);
        return Result.success();
    }

    @Data
    public static class PasswordRequest {
        @NotBlank
        private String oldPassword;
        @NotBlank
        private String newPassword;
    }
}
