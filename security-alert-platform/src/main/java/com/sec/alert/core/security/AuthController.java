package com.sec.alert.core.security;

import com.sec.alert.admin.entity.SysUserEntity;
import com.sec.alert.admin.service.SysRoleService;
import com.sec.alert.admin.service.SysUserService;
import com.sec.alert.core.common.BusinessException;
import com.sec.alert.core.common.Result;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {
    private final SysUserService userService;
    private final SysRoleService roleService;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    @PostMapping("/login")
    public Result<Map<String, Object>> login(@Valid @RequestBody LoginRequest request) {
        SysUserEntity user = userService.findByUsername(request.username);
        if (user == null || user.getStatus() != 1 || !passwordEncoder.matches(request.password, user.getPassword())) {
            throw new BusinessException(401, "用户名或密码错误");
        }
        List<String> roles = roleService.rolesForUser(user.getId());
        String token = jwtService.issue(user.getUsername(), roles);
        return Result.success(Map.of(
                "token", token,
                "tokenType", "Bearer",
                "user", Map.of("id", user.getId(), "username", user.getUsername(),
                        "realName", user.getRealName(), "roles", roles)));
    }

    @Data
    public static class LoginRequest {
        @NotBlank
        private String username;
        @NotBlank
        private String password;
    }
}
