package com.sec.alert.apimgr.adapter.config;

import com.sec.alert.apimgr.adapter.spi.SecurityProductAdapter;
import com.sec.alert.apimgr.entity.ApiInterfaceEntity;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;

@Component
public class AdapterRegistry {
    private final Map<String, SecurityProductAdapter> adapters = new HashMap<>();
    private final List<SecurityProductAdapter> springAdapters;

    public AdapterRegistry(List<SecurityProductAdapter> springAdapters) {
        this.springAdapters = springAdapters;
    }

    @PostConstruct
    void initialize() {
        springAdapters.forEach(this::register);
        ServiceLoader.load(SecurityProductAdapter.class).forEach(this::register);
    }

    public void register(SecurityProductAdapter adapter) {
        adapters.put(adapter.getAdapterCode().toUpperCase(Locale.ROOT), adapter);
    }

    public SecurityProductAdapter resolve(ApiInterfaceEntity api) {
        String nativeCode = (api.getProductType() + "_" + api.getVendor()).toUpperCase(Locale.ROOT);
        return adapters.getOrDefault(nativeCode, adapters.get("GENERIC_REST"));
    }
}
