package com.sec.alert.apimgr.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sec.alert.apimgr.entity.ApiInterfaceEntity;
import com.sec.alert.apimgr.mapper.ApiInterfaceMapper;
import com.sec.alert.core.common.BusinessException;
import com.sec.alert.core.common.PageResult;
import com.sec.alert.core.config.SensitiveConfigCipher;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;

@Service
@RequiredArgsConstructor
public class ApiInterfaceService extends ServiceImpl<ApiInterfaceMapper, ApiInterfaceEntity> {
    private final SensitiveConfigCipher cipher;
    private final JdbcTemplate jdbcTemplate;

    public PageResult<ApiInterfaceEntity> pageInterfaces(long pageNum, long pageSize, String keyword,
                                                         String productType, String vendor, Long applicationId) {
        LambdaQueryWrapper<ApiInterfaceEntity> query = new LambdaQueryWrapper<ApiInterfaceEntity>()
                .and(StringUtils.hasText(keyword), q -> q
                        .like(ApiInterfaceEntity::getApiName, keyword)
                        .or().like(ApiInterfaceEntity::getApiCode, keyword))
                .eq(StringUtils.hasText(productType), ApiInterfaceEntity::getProductType, productType)
                .eq(StringUtils.hasText(vendor), ApiInterfaceEntity::getVendor, vendor)
                .eq(applicationId != null, ApiInterfaceEntity::getApplicationId, applicationId)
                .orderByDesc(ApiInterfaceEntity::getCreateTime);
        Page<ApiInterfaceEntity> page = page(new Page<>(pageNum, pageSize), query);
        page.getRecords().forEach(entity -> {
            maskAuthConfig(entity);
            fillApplicationName(entity);
        });
        return new PageResult<>(page.getTotal(), page.getRecords(), pageNum, pageSize);
    }

    public ApiInterfaceEntity getDecrypted(Long id) {
        ApiInterfaceEntity entity = getById(id);
        if (entity == null) throw new BusinessException(404, "API 接口不存在");
        entity.setAuthConfig(cipher.decrypt(entity.getAuthConfig()));
        return entity;
    }

    @Transactional
    public Long create(ApiInterfaceEntity entity) {
        validateApplication(entity.getApplicationId());
        validateUnique(entity);
        applyDefaults(entity);
        baseMapper.purgeDeletedByApiCode(entity.getApiCode());
        entity.setAuthConfig(cipher.encrypt(entity.getAuthConfig()));
        save(entity);
        return entity.getId();
    }

    @Transactional
    public int importInterfaces(List<ApiInterfaceEntity> entities) {
        if (entities == null || entities.isEmpty()) {
            throw new BusinessException(400, "没有可导入的 API 接口");
        }
        if (entities.size() > 1000) {
            throw new BusinessException(400, "单次最多导入 1000 个 API 接口");
        }
        for (ApiInterfaceEntity entity : entities) {
            ApiInterfaceEntity existing = lambdaQuery()
                    .eq(ApiInterfaceEntity::getApiCode, entity.getApiCode())
                    .one();
            if (existing == null) {
                create(entity);
            } else {
                update(existing.getId(), entity);
            }
        }
        return entities.size();
    }

    @Transactional
    public void deletePermanently(Long id) {
        if (baseMapper.deletePermanentlyById(id) == 0) {
            throw new BusinessException(404, "API 接口不存在或已删除");
        }
    }

    @Transactional
    public void update(Long id, ApiInterfaceEntity entity) {
        if (getById(id) == null) throw new BusinessException(404, "API 接口不存在");
        entity.setId(id);
        validateApplication(entity.getApplicationId());
        validateUnique(entity);
        applyDefaults(entity);
        if ("******".equals(entity.getAuthConfig())) {
            entity.setAuthConfig(null);
        } else {
            entity.setAuthConfig(cipher.encrypt(entity.getAuthConfig()));
        }
        updateById(entity);
    }

    private void validateUnique(ApiInterfaceEntity entity) {
        long count = lambdaQuery().eq(ApiInterfaceEntity::getApiCode, entity.getApiCode())
                .ne(entity.getId() != null, ApiInterfaceEntity::getId, entity.getId()).count();
        if (count > 0) throw new BusinessException(400, "API 编码已存在");
    }

    private void validateApplication(Long applicationId) {
        if (applicationId == null) throw new BusinessException(400, "请选择 API 所属应用");
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sec_resource_application WHERE id=? AND deleted=0",
                Long.class, applicationId);
        if (count == null || count == 0) throw new BusinessException(400, "所选应用不存在或已删除");
    }

    private void applyDefaults(ApiInterfaceEntity entity) {
        if (StringUtils.hasText(entity.getApiName()) && entity.getApiName().length() > 100) {
            entity.setApiName(entity.getApiName().substring(0, 100));
        }
        if (StringUtils.hasText(entity.getApiCode()) && entity.getApiCode().length() > 100) {
            entity.setApiCode(entity.getApiCode().substring(0, 100));
        }
        if (entity.getRateLimit() == null) entity.setRateLimit(10);
        if (entity.getTimeout() == null) entity.setTimeout(5000);
        if (entity.getStatus() == null) entity.setStatus(1);
        if (!StringUtils.hasText(entity.getAuthType())) entity.setAuthType("NONE");
    }

    private void maskAuthConfig(ApiInterfaceEntity entity) {
        if (StringUtils.hasText(entity.getAuthConfig())) entity.setAuthConfig("******");
    }

    private void fillApplicationName(ApiInterfaceEntity entity) {
        if (entity.getApplicationId() == null) return;
        try {
            entity.setApplicationName(jdbcTemplate.queryForObject(
                    "SELECT app_name FROM sec_resource_application WHERE id=? AND deleted=0",
                    String.class, entity.getApplicationId()));
        } catch (Exception ignored) {
            entity.setApplicationName("应用已删除");
        }
    }
}
