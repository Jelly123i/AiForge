package com.sec.alert.core.config;

import com.sec.alert.admin.entity.SysRoleEntity;
import com.sec.alert.admin.entity.SysUserEntity;
import com.sec.alert.admin.service.SysRoleService;
import com.sec.alert.admin.service.SysUserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class DataInitializer implements ApplicationRunner {
    private final SysUserService userService;
    private final SysRoleService roleService;
    private final PasswordEncoder passwordEncoder;

    @Value("${security.bootstrap.admin-password:}")
    private String bootstrapPassword;

    @Override
    public void run(ApplicationArguments args) {
        SysUserEntity admin = userService.findByUsername("admin");
        if (admin == null) {
            if (bootstrapPassword == null || bootstrapPassword.length() < 12) {
                throw new IllegalStateException("首次启动必须通过 ADMIN_INITIAL_PASSWORD 设置至少 12 位管理员密码");
            }
            admin = new SysUserEntity();
            admin.setUsername("admin");
            admin.setPassword(passwordEncoder.encode(bootstrapPassword));
            admin.setRealName("系统管理员");
            admin.setStatus(1);
            userService.save(admin);
            log.info("已初始化管理员账号 admin");
        }
        SysRoleEntity role = roleService.lambdaQuery().eq(SysRoleEntity::getRoleCode, "ADMIN").one();
        if (role == null) {
            role = new SysRoleEntity();
            role.setRoleCode("ADMIN");
            role.setRoleName("系统管理员");
            role.setDescription("拥有平台全部权限");
            role.setStatus(1);
            roleService.save(role);
        }
        roleService.ensureUserRole(admin.getId(), role.getId());
    }
}
