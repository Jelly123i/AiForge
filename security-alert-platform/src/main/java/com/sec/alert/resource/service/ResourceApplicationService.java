package com.sec.alert.resource.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sec.alert.core.common.BusinessException;
import com.sec.alert.core.common.PageResult;
import com.sec.alert.resource.entity.ResourceApplicationEntity;
import com.sec.alert.resource.mapper.ResourceApplicationMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.sql.DatabaseMetaData;
import java.sql.ResultSet;

@Service
@RequiredArgsConstructor
public class ResourceApplicationService extends ServiceImpl<ResourceApplicationMapper, ResourceApplicationEntity> {
    private final JdbcTemplate jdbcTemplate;

    @PostConstruct
    public void ensureSchema() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS sec_resource_application (
                    id BIGINT PRIMARY KEY,
                    app_name VARCHAR(100) NOT NULL,
                    app_code VARCHAR(100) NOT NULL UNIQUE,
                    vendor VARCHAR(100),
                    product_type VARCHAR(50),
                    base_url VARCHAR(500),
                    description VARCHAR(1000),
                    status TINYINT NOT NULL DEFAULT 1,
                    create_time DATETIME NOT NULL,
                    update_time DATETIME NOT NULL,
                    deleted TINYINT NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute((ConnectionCallback<Void>) connection -> {
            DatabaseMetaData metadata = connection.getMetaData();
            boolean exists;
            try (ResultSet columns = metadata.getColumns(null, null, "SEC_API_INTERFACE", "APPLICATION_ID")) {
                exists = columns.next();
            }
            if (!exists) {
                try (ResultSet columns = metadata.getColumns(null, null, "sec_api_interface", "application_id")) {
                    exists = columns.next();
                }
            }
            if (!exists) {
                try (var statement = connection.createStatement()) {
                    statement.execute("ALTER TABLE sec_api_interface ADD COLUMN application_id BIGINT");
                }
            }
            return null;
        });
    }

    public PageResult<ResourceApplicationEntity> pageApplications(long pageNum, long pageSize, String keyword) {
        LambdaQueryWrapper<ResourceApplicationEntity> query = new LambdaQueryWrapper<ResourceApplicationEntity>()
                .and(StringUtils.hasText(keyword), wrapper -> wrapper
                        .like(ResourceApplicationEntity::getAppName, keyword)
                        .or().like(ResourceApplicationEntity::getAppCode, keyword)
                        .or().like(ResourceApplicationEntity::getVendor, keyword))
                .orderByDesc(ResourceApplicationEntity::getCreateTime);
        Page<ResourceApplicationEntity> page = page(new Page<>(pageNum, pageSize), query);
        page.getRecords().forEach(this::fillApiCount);
        return new PageResult<>(page.getTotal(), page.getRecords(), pageNum, pageSize);
    }

    @Transactional
    public Long createApplication(ResourceApplicationEntity entity) {
        validate(entity);
        entity.setStatus(entity.getStatus() == null ? 1 : entity.getStatus());
        save(entity);
        return entity.getId();
    }

    @Transactional
    public void updateApplication(Long id, ResourceApplicationEntity entity) {
        if (getById(id) == null) throw new BusinessException(404, "应用不存在");
        entity.setId(id);
        validate(entity);
        updateById(entity);
    }

    @Transactional
    public void deleteApplication(Long id) {
        ResourceApplicationEntity entity = getById(id);
        if (entity == null) throw new BusinessException(404, "应用不存在");
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sec_api_interface WHERE deleted=0 AND application_id=?", Long.class, id);
        if (count != null && count > 0) {
            throw new BusinessException(409, "应用下仍有关联 API，请先迁移或删除接口");
        }
        removeById(id);
    }

    private void validate(ResourceApplicationEntity entity) {
        if (!StringUtils.hasText(entity.getAppName()) || !StringUtils.hasText(entity.getAppCode())) {
            throw new BusinessException(400, "应用名称和应用编码不能为空");
        }
        long duplicate = lambdaQuery().eq(ResourceApplicationEntity::getAppCode, entity.getAppCode())
                .ne(entity.getId() != null, ResourceApplicationEntity::getId, entity.getId()).count();
        if (duplicate > 0) throw new BusinessException(400, "应用编码已存在");
        if (entity.getAppName().length() > 100) entity.setAppName(entity.getAppName().substring(0, 100));
        if (entity.getAppCode().length() > 100) entity.setAppCode(entity.getAppCode().substring(0, 100));
    }

    private void fillApiCount(ResourceApplicationEntity entity) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sec_api_interface WHERE deleted=0 AND application_id=?", Long.class, entity.getId());
        entity.setApiCount(count == null ? 0 : count);
    }
}
