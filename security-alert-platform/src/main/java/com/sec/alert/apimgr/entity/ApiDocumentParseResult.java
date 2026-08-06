package com.sec.alert.apimgr.entity;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class ApiDocumentParseResult {
    private String fileName;
    private String documentType;
    private String vendor;
    private String productType;
    private String baseUrl;
    private Integer confidence;
    private List<String> warnings = new ArrayList<>();
    private List<ApiCandidate> interfaces = new ArrayList<>();

    @Data
    public static class ApiCandidate {
        private String apiName;
        private String apiCode;
        private String vendor;
        private String productType;
        private String requestMethod;
        private String requestUrl;
        private String authType = "NONE";
        private String authConfig = "{}";
        private String requestParams = "{}";
        private String responseMapping = "{}";
        private Integer rateLimit = 10;
        private Integer timeout = 5000;
        private Integer status = 1;
        private Integer confidence;
        private String source;
        private List<String> warnings = new ArrayList<>();
    }
}
