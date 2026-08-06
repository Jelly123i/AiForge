package com.sec.alert.apimgr.adapter.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import com.sec.alert.alert.entity.StandardAlertDTO;
import com.sec.alert.apimgr.adapter.config.HttpApiExecutor;
import com.sec.alert.apimgr.adapter.spi.ProductInfoDTO;
import com.sec.alert.apimgr.adapter.spi.SecurityProductAdapter;
import com.sec.alert.apimgr.entity.ApiInterfaceEntity;
import com.sec.alert.core.common.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class GenericRestAdapter implements SecurityProductAdapter {
    private final HttpApiExecutor executor;
    private final ObjectMapper objectMapper;

    @Override
    public String getAdapterCode() {
        return "GENERIC_REST";
    }

    @Override
    public boolean testConnect(ApiInterfaceEntity apiConfig) {
        return executor.execute(apiConfig, Map.of()).successful();
    }

    @Override
    public List<StandardAlertDTO> pullAlerts(ApiInterfaceEntity apiConfig, Map<String, Object> params) {
        HttpApiExecutor.HttpResult result = executor.execute(apiConfig, params);
        if (!result.successful()) {
            throw new BusinessException("厂商接口返回状态码 " + result.statusCode());
        }
        try {
            Map<String, Object> mapping = readMapping(apiConfig.getResponseMapping());
            String listPath = String.valueOf(mapping.getOrDefault("listPath", "$"));
            Map<String, String> fields = objectMapper.convertValue(mapping.getOrDefault("fields", Map.of()),
                    new TypeReference<>() {});
            Object document = JsonPath.parse(result.body()).read(listPath);
            List<?> rows = document instanceof List<?> list ? list : List.of(document);
            List<StandardAlertDTO> alerts = new ArrayList<>(rows.size());
            for (Object row : rows) {
                String raw = objectMapper.writeValueAsString(row);
                alerts.add(normalize(JsonPath.parse(raw), fields, apiConfig, raw));
            }
            return alerts;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException("响应字段映射失败: " + e.getMessage());
        }
    }

    @Override
    public ProductInfoDTO getProductInfo(ApiInterfaceEntity apiConfig) {
        return new ProductInfoDTO(apiConfig.getVendor(), apiConfig.getProductType(), "REST",
                "通用配置化 REST API 适配器");
    }

    private StandardAlertDTO normalize(com.jayway.jsonpath.DocumentContext row, Map<String, String> fields,
                                       ApiInterfaceEntity api, String raw) {
        StandardAlertDTO alert = new StandardAlertDTO();
        alert.setAlertId(text(row, fields.get("alertId"), UUID.randomUUID().toString()));
        alert.setAlertTime(parseTime(text(row, fields.get("alertTime"), null)));
        alert.setLevel(normalizeLevel(text(row, fields.get("level"), "INFO")));
        alert.setLevelName(levelName(alert.getLevel()));
        alert.setAlertType(text(row, fields.get("alertType"), "未知类型"));
        alert.setAlertName(text(row, fields.get("alertName"), "安全告警"));
        alert.setDescription(text(row, fields.get("description"), ""));
        alert.setVendor(api.getVendor());
        alert.setProductType(api.getProductType());
        alert.setDeviceName(text(row, fields.get("deviceName"), ""));
        alert.setDeviceIp(text(row, fields.get("deviceIp"), ""));
        alert.setSrcIp(text(row, fields.get("srcIp"), ""));
        alert.setSrcPort(number(row, fields.get("srcPort")));
        alert.setDstIp(text(row, fields.get("dstIp"), ""));
        alert.setDstPort(number(row, fields.get("dstPort")));
        alert.setProtocol(text(row, fields.get("protocol"), ""));
        alert.setRawData(raw);
        alert.setStatus(0);
        alert.setCreateTime(LocalDateTime.now());
        return alert;
    }

    private Map<String, Object> readMapping(String json) throws Exception {
        if (!StringUtils.hasText(json)) {
            throw new BusinessException(400, "请配置 responseMapping");
        }
        return objectMapper.readValue(json, new TypeReference<>() {});
    }

    private String text(com.jayway.jsonpath.DocumentContext row, String path, String fallback) {
        if (!StringUtils.hasText(path)) return fallback;
        try {
            Object value = row.read(path);
            return value == null ? fallback : String.valueOf(value);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private Integer number(com.jayway.jsonpath.DocumentContext row, String path) {
        String value = text(row, path, null);
        try {
            return value == null ? null : Integer.valueOf(value);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private LocalDateTime parseTime(String value) {
        if (!StringUtils.hasText(value)) return LocalDateTime.now();
        List<DateTimeFormatter> formats = List.of(
                DateTimeFormatter.ISO_LOCAL_DATE_TIME,
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
                DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"));
        for (DateTimeFormatter format : formats) {
            try {
                return LocalDateTime.parse(value, format);
            } catch (Exception ignored) { }
        }
        try {
            return OffsetDateTime.parse(value).toLocalDateTime();
        } catch (Exception ignored) {
            return LocalDateTime.now();
        }
    }

    private String normalizeLevel(String value) {
        String upper = value.toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "CRITICAL", "SEVERE", "4" -> "CRITICAL";
            case "HIGH", "3" -> "HIGH";
            case "WARNING", "WARN", "MEDIUM", "2" -> "WARNING";
            default -> "INFO";
        };
    }

    private String levelName(String level) {
        return switch (level) {
            case "CRITICAL" -> "严重";
            case "HIGH" -> "高危";
            case "WARNING" -> "中危";
            default -> "低危";
        };
    }
}
