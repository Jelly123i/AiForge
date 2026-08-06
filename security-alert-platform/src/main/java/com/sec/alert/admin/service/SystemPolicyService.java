package com.sec.alert.admin.service;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sec.alert.admin.entity.SystemPolicyEntity;
import com.sec.alert.admin.mapper.SystemPolicyMapper;
import com.sec.alert.core.common.BusinessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SystemPolicyService extends ServiceImpl<SystemPolicyMapper, SystemPolicyEntity> {
    private static final long POLICY_ID = 1L;

    @Transactional
    public synchronized SystemPolicyEntity getPolicy() {
        SystemPolicyEntity policy = getById(POLICY_ID);
        if (policy == null) {
            policy = defaults();
            save(policy);
        }
        return policy;
    }

    @Transactional
    public SystemPolicyEntity updatePolicy(SystemPolicyEntity policy) {
        normalize(policy);
        policy.setId(POLICY_ID);
        saveOrUpdate(policy);
        return policy;
    }

    public void validatePassword(String password) {
        SystemPolicyEntity policy = getPolicy();
        if (password == null || password.length() < policy.getPasswordLength()) {
            throw new BusinessException(400, "新密码长度不能少于 " + policy.getPasswordLength() + " 位");
        }
        if (Boolean.TRUE.equals(policy.getStrongPassword())
                && (!password.matches(".*[A-Za-z].*")
                || !password.matches(".*\\d.*")
                || !password.matches(".*[^A-Za-z0-9].*"))) {
            throw new BusinessException(400, "新密码必须同时包含字母、数字和特殊字符");
        }
    }

    private SystemPolicyEntity defaults() {
        SystemPolicyEntity policy = new SystemPolicyEntity();
        policy.setId(POLICY_ID);
        policy.setPasswordLength(12);
        policy.setLoginAttempts(5);
        policy.setSessionTimeout(30);
        policy.setStrongPassword(true);
        policy.setAuditEnabled(true);
        return policy;
    }

    private void normalize(SystemPolicyEntity policy) {
        if (policy.getPasswordLength() == null || policy.getPasswordLength() < 8 || policy.getPasswordLength() > 64) {
            throw new BusinessException(400, "口令最小长度必须在 8 到 64 位之间");
        }
        if (policy.getLoginAttempts() == null || policy.getLoginAttempts() < 3 || policy.getLoginAttempts() > 10) {
            throw new BusinessException(400, "登录失败锁定次数必须在 3 到 10 次之间");
        }
        if (policy.getSessionTimeout() == null || policy.getSessionTimeout() < 5 || policy.getSessionTimeout() > 1440) {
            throw new BusinessException(400, "会话超时时间必须在 5 到 1440 分钟之间");
        }
        if (policy.getStrongPassword() == null) policy.setStrongPassword(true);
        if (policy.getAuditEnabled() == null) policy.setAuditEnabled(true);
    }
}
