package com.sec.alert.apimgr.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sec.alert.apimgr.entity.ApiCallLogEntity;
import com.sec.alert.apimgr.mapper.ApiCallLogMapper;
import com.sec.alert.core.common.PageResult;
import org.springframework.stereotype.Service;

@Service
public class ApiCallLogService extends ServiceImpl<ApiCallLogMapper, ApiCallLogEntity> {
    public PageResult<ApiCallLogEntity> pageLogs(long pageNum, long pageSize, Long apiId) {
        Page<ApiCallLogEntity> page = lambdaQuery()
                .eq(apiId != null, ApiCallLogEntity::getApiId, apiId)
                .orderByDesc(ApiCallLogEntity::getCallTime)
                .page(new Page<>(pageNum, pageSize));
        return new PageResult<>(page.getTotal(), page.getRecords(), pageNum, pageSize);
    }
}
