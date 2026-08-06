package com.sec.alert.apimgr.adapter.spi;

import com.sec.alert.alert.entity.StandardAlertDTO;
import com.sec.alert.apimgr.entity.ApiInterfaceEntity;
import java.util.List;
import java.util.Map;

public interface SecurityProductAdapter {
    String getAdapterCode();
    boolean testConnect(ApiInterfaceEntity apiConfig);
    List<StandardAlertDTO> pullAlerts(ApiInterfaceEntity apiConfig, Map<String, Object> params);
    ProductInfoDTO getProductInfo(ApiInterfaceEntity apiConfig);
}
