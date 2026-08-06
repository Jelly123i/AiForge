package com.sec.alert.apimgr.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sec.alert.apimgr.entity.AutomationRunEntity;
import com.sec.alert.apimgr.mapper.AutomationRunMapper;
import com.sec.alert.core.common.PageResult;
import org.springframework.stereotype.Service;

@Service
public class AutomationRunService extends ServiceImpl<AutomationRunMapper, AutomationRunEntity> {
    public PageResult<AutomationRunEntity> pageRuns(long pageNum, long pageSize, Long scenarioId) {
        LambdaQueryWrapper<AutomationRunEntity> query = new LambdaQueryWrapper<AutomationRunEntity>()
                .eq(scenarioId != null, AutomationRunEntity::getScenarioId, scenarioId)
                .orderByDesc(AutomationRunEntity::getStartTime);
        Page<AutomationRunEntity> page = page(new Page<>(pageNum, pageSize), query);
        return new PageResult<>(page.getTotal(), page.getRecords(), pageNum, pageSize);
    }
}
