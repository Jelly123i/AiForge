package com.sec.alert.alert.service;

import com.sec.alert.alert.pipeline.AlertPipeline;
import com.sec.alert.apimgr.adapter.config.AdapterRegistry;
import com.sec.alert.apimgr.entity.ApiInterfaceEntity;
import com.sec.alert.apimgr.service.ApiInterfaceService;
import com.sec.alert.core.common.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class AlertCollectionService {
    private final ApiInterfaceService interfaceService;
    private final AdapterRegistry adapterRegistry;
    private final AlertPipeline pipeline;

    public int collect(Long apiId, Map<String, Object> params) {
        ApiInterfaceEntity api = interfaceService.getDecrypted(apiId);
        if (api.getStatus() == null || api.getStatus() != 1) {
            throw new BusinessException(400, "API 接口已禁用");
        }
        log.info("开始执行告警采集, apiId={}, apiCode={}", apiId, api.getApiCode());
        var alerts = adapterRegistry.resolve(api).pullAlerts(api, params);
        pipeline.publish(alerts);
        log.info("告警采集完成, apiId={}, 拉取数量={}", apiId, alerts.size());
        return alerts.size();
    }
}
