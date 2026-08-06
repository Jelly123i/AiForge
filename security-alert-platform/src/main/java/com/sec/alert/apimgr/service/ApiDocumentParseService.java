package com.sec.alert.apimgr.service;

import com.sec.alert.admin.service.AiProductIntegrationService;
import com.sec.alert.apimgr.entity.ApiDocumentParseResult;
import com.sec.alert.core.common.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ApiDocumentParseService {
    private static final long MAX_SIZE = 20L * 1024 * 1024;
    private static final Set<String> EXTENSIONS = Set.of("json", "yaml", "yml", "docx", "pdf", "html", "htm");
    private static final Set<String> METHODS = Set.of("GET", "POST", "PUT");
    private final AiProductIntegrationService aiIntegrationService;
    private final AiDocumentParseProgressService progressService;

    public ApiDocumentParseResult parse(MultipartFile file, String vendorOverride,
                                        String productTypeOverride, String baseUrlOverride, String jobId) {
        validate(file);
        progressService.start(jobId);
        if (!aiIntegrationService.enabled()) {
            throw new BusinessException(400, "AI 文档解析能力未启用，请先在系统维护的产品对接中完成配置");
        }

        try {
            ApiDocumentParseResult result = aiIntegrationService.parseDocument(
                            file, vendorOverride, productTypeOverride, baseUrlOverride, jobId)
                    .orElseThrow(() -> new BusinessException(502, "AI 服务未返回解析结果"));
            progressService.update(jobId, 94, "正在校验并规范化接口字段…", 0, 0);
            applyOverrides(result, vendorOverride, productTypeOverride, baseUrlOverride);
            normalize(result);
            if (result.getInterfaces().isEmpty()) {
                throw new BusinessException(502, "AI 未识别到任何 API 接口");
            }
            progressService.complete(jobId);
            return result;
        } catch (BusinessException failure) {
            progressService.fail(jobId);
            throw new BusinessException(502, "AI 文档解析失败：" + failure.getMessage());
        }
    }

    private void normalize(ApiDocumentParseResult result) {
        if (!StringUtils.hasText(result.getVendor())) result.setVendor("待确认厂商");
        if (!StringUtils.hasText(result.getProductType())) {
            result.setProductType("待确认");
            result.getWarnings().add("AI 未能确定产品类型，请导入前确认");
        }
        Set<String> codes = new HashSet<>();
        result.setInterfaces(result.getInterfaces().stream().filter(candidate -> {
            candidate.setVendor(result.getVendor());
            candidate.setProductType(result.getProductType());
            candidate.setRequestMethod(Objects.requireNonNullElse(candidate.getRequestMethod(), "").toUpperCase(Locale.ROOT));
            candidate.setRequestUrl(joinUrl(result.getBaseUrl(), candidate.getRequestUrl()));
            candidate.setApiName(truncate(first(candidate.getApiName(),
                    candidate.getRequestMethod() + " " + candidate.getRequestUrl()), 100));
            if (!StringUtils.hasText(candidate.getApiCode())) {
                candidate.setApiCode(sanitizeCode(candidate.getRequestMethod() + "_" + candidate.getRequestUrl()));
            }
            candidate.setApiCode(sanitizeCode(candidate.getApiCode()));
            String baseCode = candidate.getApiCode();
            int suffix = 2;
            while (!codes.add(candidate.getApiCode())) {
                String suffixText = "_" + suffix++;
                candidate.setApiCode(truncate(baseCode, 100 - suffixText.length()) + suffixText);
            }
            return METHODS.contains(candidate.getRequestMethod()) && StringUtils.hasText(candidate.getRequestUrl());
        }).toList());
        int average = (int) result.getInterfaces().stream()
                .mapToInt(candidate -> Objects.requireNonNullElse(candidate.getConfidence(), 70))
                .average().orElse(0);
        result.setConfidence(average);
    }

    private void applyOverrides(ApiDocumentParseResult result, String vendor, String productType, String baseUrl) {
        if (StringUtils.hasText(vendor)) result.setVendor(vendor.trim());
        if (StringUtils.hasText(productType)) result.setProductType(productType.trim().toUpperCase(Locale.ROOT));
        if (StringUtils.hasText(baseUrl)) result.setBaseUrl(baseUrl.trim());
    }

    private void validate(MultipartFile file) {
        if (file == null || file.isEmpty()) throw new BusinessException("请选择待解析文档");
        if (file.getSize() > MAX_SIZE) throw new BusinessException("文档不能超过 20 MB");
        String fileName = Objects.requireNonNullElse(file.getOriginalFilename(), "");
        int dot = fileName.lastIndexOf('.');
        String extension = dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!EXTENSIONS.contains(extension)) throw new BusinessException("仅支持 JSON、YAML、DOCX、PDF、HTML");
    }

    private String first(String... values) {
        return Arrays.stream(values).filter(StringUtils::hasText).findFirst().orElse("");
    }

    private String truncate(String value, int maxLength) {
        return value.length() > maxLength ? value.substring(0, maxLength) : value;
    }

    private String sanitizeCode(String value) {
        String code = Objects.requireNonNullElse(value, "API").replaceAll("[^A-Za-z0-9]+", "_")
                .replaceAll("^_+|_+$", "").toUpperCase(Locale.ROOT);
        return code.length() > 100 ? code.substring(0, 100) : code;
    }

    private String joinUrl(String base, String path) {
        if (!StringUtils.hasText(path)) return "";
        if (!StringUtils.hasText(base)) return path;
        try {
            URI baseUri = URI.create(base.trim());
            URI pathUri = URI.create(path.trim());
            String basePath = Objects.requireNonNullElse(baseUri.getPath(), "").replaceAll("/+$", "");
            String requestPath = pathUri.isAbsolute()
                    ? Objects.requireNonNullElse(pathUri.getPath(), "")
                    : "/" + path.trim().replaceAll("^/+", "");
            if (StringUtils.hasText(basePath)) {
                String duplicate = basePath + basePath;
                while (requestPath.startsWith(duplicate + "/") || requestPath.equals(duplicate)) {
                    requestPath = requestPath.substring(basePath.length());
                }
            }
            String joinedPath = requestPath.equals(basePath) || requestPath.startsWith(basePath + "/")
                    ? requestPath
                    : basePath + "/" + requestPath.replaceAll("^/+", "");
            String query = pathUri.getRawQuery() == null ? "" : "?" + pathUri.getRawQuery();
            return baseUri.getScheme() + "://" + baseUri.getRawAuthority() + joinedPath + query;
        } catch (Exception ignored) {
            return base.replaceAll("/+$", "") + "/" + path.replaceAll("^/+", "");
        }
    }
}
