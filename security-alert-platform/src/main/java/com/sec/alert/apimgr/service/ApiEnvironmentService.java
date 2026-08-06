package com.sec.alert.apimgr.service;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sec.alert.apimgr.entity.ApiEnvironmentEntity;
import com.sec.alert.apimgr.mapper.ApiEnvironmentMapper;
import com.sec.alert.core.common.BusinessException;
import com.sec.alert.core.config.SensitiveConfigCipher;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;

@Service
@RequiredArgsConstructor
public class ApiEnvironmentService extends ServiceImpl<ApiEnvironmentMapper, ApiEnvironmentEntity> {
    private final JdbcTemplate jdbcTemplate;
    private final SensitiveConfigCipher cipher;

    @PostConstruct
    public void ensureSchema() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS sec_api_environment (
                    id BIGINT PRIMARY KEY,
                    application_id BIGINT NOT NULL,
                    environment_name VARCHAR(100) NOT NULL,
                    environment_code VARCHAR(100) NOT NULL,
                    base_url VARCHAR(500),
                    variables TEXT,
                    default_environment TINYINT NOT NULL DEFAULT 0,
                    status TINYINT NOT NULL DEFAULT 1,
                    create_time DATETIME NOT NULL,
                    update_time DATETIME NOT NULL,
                    deleted TINYINT NOT NULL DEFAULT 0,
                    UNIQUE(application_id, environment_code)
                )
                """);
    }

    @Transactional
    public List<ApiEnvironmentEntity> listByApplication(Long applicationId) {
        validateApplication(applicationId);
        List<ApiEnvironmentEntity> environments = lambdaQuery()
                .eq(ApiEnvironmentEntity::getApplicationId, applicationId)
                .orderByDesc(ApiEnvironmentEntity::getDefaultEnvironment)
                .orderByAsc(ApiEnvironmentEntity::getCreateTime)
                .list();
        if (environments.isEmpty()) {
            ApiEnvironmentEntity environment = new ApiEnvironmentEntity();
            environment.setApplicationId(applicationId);
            environment.setEnvironmentName("默认环境");
            environment.setEnvironmentCode("DEFAULT");
            environment.setBaseUrl(jdbcTemplate.queryForObject(
                    "SELECT base_url FROM sec_resource_application WHERE id=? AND deleted=0",
                    String.class, applicationId));
            environment.setVariables("{}");
            environment.setDefaultEnvironment(1);
            environment.setStatus(1);
            create(environment);
            environments = List.of(getById(environment.getId()));
        }
        environments.forEach(this::decryptVariables);
        return environments;
    }

    public ApiEnvironmentEntity getDecrypted(Long id) {
        if (id == null) return null;
        ApiEnvironmentEntity environment = getById(id);
        if (environment == null) throw new BusinessException(404, "调试环境不存在");
        decryptVariables(environment);
        return environment;
    }

    @Transactional
    public Long create(ApiEnvironmentEntity environment) {
        validate(environment);
        if (environment.getDefaultEnvironment() == null) environment.setDefaultEnvironment(0);
        if (environment.getStatus() == null) environment.setStatus(1);
        if (!StringUtils.hasText(environment.getVariables())) environment.setVariables("{}");
        if (environment.getDefaultEnvironment() == 1) clearDefault(environment.getApplicationId(), null);
        environment.setVariables(cipher.encrypt(environment.getVariables()));
        save(environment);
        return environment.getId();
    }

    @Transactional
    public void update(Long id, ApiEnvironmentEntity environment) {
        ApiEnvironmentEntity existing = getById(id);
        if (existing == null) throw new BusinessException(404, "调试环境不存在");
        environment.setId(id);
        validate(environment);
        if (environment.getDefaultEnvironment() == null) {
            environment.setDefaultEnvironment(existing.getDefaultEnvironment());
        }
        if (environment.getStatus() == null) environment.setStatus(existing.getStatus());
        if (!StringUtils.hasText(environment.getVariables()) || "******".equals(environment.getVariables())) {
            environment.setVariables(null);
        } else {
            environment.setVariables(cipher.encrypt(environment.getVariables()));
        }
        if (environment.getDefaultEnvironment() == 1) clearDefault(environment.getApplicationId(), id);
        updateById(environment);
    }

    @Transactional
    public void deleteEnvironment(Long id) {
        ApiEnvironmentEntity environment = getById(id);
        if (environment == null) throw new BusinessException(404, "调试环境不存在");
        long count = lambdaQuery()
                .eq(ApiEnvironmentEntity::getApplicationId, environment.getApplicationId())
                .count();
        if (count <= 1) throw new BusinessException(400, "至少保留一个调试环境");
        jdbcTemplate.update("DELETE FROM sec_api_environment WHERE id=?", id);
    }

    private void validate(ApiEnvironmentEntity environment) {
        validateApplication(environment.getApplicationId());
        if (!StringUtils.hasText(environment.getEnvironmentName())
                || !StringUtils.hasText(environment.getEnvironmentCode())) {
            throw new BusinessException(400, "环境名称和编码不能为空");
        }
        long duplicate = lambdaQuery()
                .eq(ApiEnvironmentEntity::getApplicationId, environment.getApplicationId())
                .eq(ApiEnvironmentEntity::getEnvironmentCode, environment.getEnvironmentCode())
                .ne(environment.getId() != null, ApiEnvironmentEntity::getId, environment.getId())
                .count();
        if (duplicate > 0) throw new BusinessException(400, "环境编码已存在");
    }

    private void validateApplication(Long applicationId) {
        if (applicationId == null) throw new BusinessException(400, "应用不能为空");
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sec_resource_application WHERE id=? AND deleted=0",
                Long.class, applicationId);
        if (count == null || count == 0) throw new BusinessException(404, "应用不存在");
    }

    private void clearDefault(Long applicationId, Long exceptId) {
        lambdaUpdate()
                .eq(ApiEnvironmentEntity::getApplicationId, applicationId)
                .ne(exceptId != null, ApiEnvironmentEntity::getId, exceptId)
                .set(ApiEnvironmentEntity::getDefaultEnvironment, 0)
                .update();
    }

    private void decryptVariables(ApiEnvironmentEntity environment) {
        environment.setVariables(cipher.decrypt(environment.getVariables()));
    }
}
