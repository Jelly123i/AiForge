package com.sec.alert.admin.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sec.alert.admin.entity.SysUserEntity;
import com.sec.alert.admin.mapper.SysUserMapper;
import com.sec.alert.core.common.BusinessException;
import com.sec.alert.core.common.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class SysUserService extends ServiceImpl<SysUserMapper, SysUserEntity> {
    private static final int MAX_SENSITIVE_FAILURES = 5;
    private static final Duration SENSITIVE_FAILURE_WINDOW = Duration.ofMinutes(10);
    private static final Duration SENSITIVE_LOCK_DURATION = Duration.ofMinutes(15);

    private final PasswordEncoder passwordEncoder;
    private final SystemPolicyService policyService;
    private final ConcurrentHashMap<String, SensitiveAttempt> sensitiveAttempts = new ConcurrentHashMap<>();

    public SysUserEntity findByUsername(String username) {
        return getOne(new LambdaQueryWrapper<SysUserEntity>()
                .eq(SysUserEntity::getUsername, username), false);
    }

    public void verifyPassword(String username, String password) {
        SysUserEntity user = findByUsername(username);
        if (user == null || !StringUtils.hasText(password) || !passwordEncoder.matches(password, user.getPassword())) {
            throw new BusinessException(400, "管理员密码校验失败");
        }
        if (!Integer.valueOf(1).equals(user.getStatus())) {
            throw new BusinessException(403, "当前管理员账号已停用");
        }
    }

    public void verifySensitivePassword(String username, String password) {
        Instant now = Instant.now();
        SensitiveAttempt current = sensitiveAttempts.get(username);
        if (current != null && current.lockedUntil() != null && current.lockedUntil().isAfter(now)) {
            throw new BusinessException(429, "高危操作密码校验失败次数过多，请稍后再试");
        }
        try {
            verifyPassword(username, password);
            sensitiveAttempts.remove(username);
        } catch (BusinessException error) {
            if (error.getCode() != 400) throw error;
            SensitiveAttempt updated = sensitiveAttempts.compute(username, (key, previous) -> {
                int failures = previous == null || previous.windowStartedAt().isBefore(now.minus(SENSITIVE_FAILURE_WINDOW))
                        ? 1 : previous.failures() + 1;
                Instant window = failures == 1 ? now : previous.windowStartedAt();
                Instant lockedUntil = failures >= MAX_SENSITIVE_FAILURES ? now.plus(SENSITIVE_LOCK_DURATION) : null;
                return new SensitiveAttempt(failures, window, lockedUntil);
            });
            if (updated.lockedUntil() != null) {
                throw new BusinessException(429, "高危操作密码校验失败次数过多，已临时锁定 15 分钟");
            }
            throw error;
        }
    }

    public PageResult<SysUserEntity> pageUsers(long pageNum, long pageSize, String keyword) {
        LambdaQueryWrapper<SysUserEntity> query = new LambdaQueryWrapper<SysUserEntity>()
                .like(StringUtils.hasText(keyword), SysUserEntity::getUsername, keyword)
                .or(StringUtils.hasText(keyword))
                .like(StringUtils.hasText(keyword), SysUserEntity::getRealName, keyword)
                .orderByDesc(SysUserEntity::getCreateTime);
        Page<SysUserEntity> page = page(new Page<>(pageNum, pageSize), query);
        return new PageResult<>(page.getTotal(), page.getRecords(), pageNum, pageSize);
    }

    @Transactional
    public Long createUser(SysUserEntity user) {
        if (findByUsername(user.getUsername()) != null) {
            throw new BusinessException(400, "用户名已存在");
        }
        policyService.validatePassword(user.getPassword());
        user.setPassword(passwordEncoder.encode(user.getPassword()));
        user.setStatus(user.getStatus() == null ? 1 : user.getStatus());
        save(user);
        return user.getId();
    }

    @Transactional
    public void updatePassword(Long id, String oldPassword, String newPassword) {
        SysUserEntity user = getById(id);
        updatePassword(user, oldPassword, newPassword);
    }

    @Transactional
    public void updatePassword(String username, String oldPassword, String newPassword) {
        SysUserEntity user = findByUsername(username);
        updatePassword(user, oldPassword, newPassword);
    }

    private void updatePassword(SysUserEntity user, String oldPassword, String newPassword) {
        if (user == null || !passwordEncoder.matches(oldPassword, user.getPassword())) {
            throw new BusinessException(400, "原密码不正确");
        }
        policyService.validatePassword(newPassword);
        user.setPassword(passwordEncoder.encode(newPassword));
        updateById(user);
    }

    private record SensitiveAttempt(int failures, Instant windowStartedAt, Instant lockedUntil) {}
}
