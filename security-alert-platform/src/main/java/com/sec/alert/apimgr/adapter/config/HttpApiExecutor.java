package com.sec.alert.apimgr.adapter.config;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import com.sec.alert.apimgr.entity.ApiInterfaceEntity;
import com.sec.alert.core.common.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.concurrent.ThreadLocalRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
public class HttpApiExecutor {
    private final ObjectMapper objectMapper;
    private final ApiDebugScriptExecutor scriptExecutor;
    private final ApiDebugDatabaseExecutor databaseExecutor;
    private final HttpClient standardClient = createClient(false, true);
    private final HttpClient redirectClient = createClient(true, true);
    private final HttpClient insecureClient = createClient(false, false);
    private final HttpClient insecureRedirectClient = createClient(true, false);
    private final Map<String, CachedToken> oauthTokenCache = new ConcurrentHashMap<>();

    public HttpResult execute(ApiInterfaceEntity api, Map<String, Object> dynamicParams) {
        try {
            Map<String, Object> configured = readMap(api.getRequestParams());
            Map<String, Object> dynamic = dynamicParams == null ? Map.of() : dynamicParams;
            Map<String, Object> settings = settings(configured, dynamic);
            Map<String, Object> environment = section(configured, dynamic, "__environment");
            Map<String, Object> environmentVariables = new LinkedHashMap<>(asMap(environment.get("variables")));
            boolean globalCookiesEnabled = Boolean.parseBoolean(String.valueOf(
                    environmentVariables.remove("__globalCookiesEnabled")));
            Map<String, Object> globalCookies = new LinkedHashMap<>(asMap(
                    environmentVariables.remove("__globalCookies")));
            Map<String, Object> globalCookieDomains = new LinkedHashMap<>(asMap(
                    environmentVariables.remove("__globalCookieDomains")));
            Map<String, Object> variables = new LinkedHashMap<>(environmentVariables);
            variables.putAll(section(configured, dynamic, "__variables"));
            List<Map<String, Object>> preOperationResults =
                    executePreOperations(configured, dynamic, variables);
            String method = String.valueOf(dynamic.getOrDefault("__method",
                    configured.getOrDefault("__method", api.getRequestMethod()))).toUpperCase();
            String configuredUrl = String.valueOf(dynamic.getOrDefault("__url",
                    configured.getOrDefault("__url", api.getRequestUrl())));
            String url = replaceDynamicValues(replaceVariables(configuredUrl, variables));
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                String baseUrl = replaceDynamicValues(replaceVariables(
                        String.valueOf(environment.getOrDefault("baseUrl", "")), variables));
                if (StringUtils.hasText(baseUrl)) {
                    url = baseUrl.replaceAll("/+$", "") + "/" + url.replaceAll("^/+", "");
                }
            }
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                throw new BusinessException(400, "接口地址缺少 HTTP/HTTPS 前置 URL，请配置调试环境");
            }

            boolean structured = structured(configured) || structured(dynamic);
            Map<String, Object> pathParams = new LinkedHashMap<>();
            Map<String, Object> queryParams = new LinkedHashMap<>();
            Map<String, Object> headerParams = new LinkedHashMap<>();
            Map<String, Object> bodyParams = new LinkedHashMap<>();
            Map<String, Object> cookieParams = new LinkedHashMap<>();
            String bodyType = String.valueOf(dynamic.getOrDefault("__bodyType",
                    configured.getOrDefault("__bodyType", "GET".equals(method) ? "NONE" : "JSON"))).toUpperCase();
            Object bodyValue = dynamic.containsKey("__body") ? dynamic.get("__body") : configured.get("__body");
            if (structured) {
                mergeSection(pathParams, configured, dynamic, "__path");
                mergeSection(queryParams, configured, dynamic, "__query");
                mergeSection(headerParams, configured, dynamic, "__headers");
                mergeSection(cookieParams, configured, dynamic, "__cookies");
                mergeSection(bodyParams, configured, dynamic, "__body");
                dynamic.entrySet().stream().filter(entry -> !entry.getKey().startsWith("__"))
                        .forEach(entry -> ("GET".equals(method) ? queryParams : bodyParams)
                                .put(entry.getKey(), entry.getValue()));
            } else {
                Map<String, Object> merged = new LinkedHashMap<>(configured);
                merged.putAll(dynamic);
                for (var entry : new LinkedHashMap<>(merged).entrySet()) {
                    if (url.contains("{" + entry.getKey() + "}")) {
                        pathParams.put(entry.getKey(), entry.getValue());
                        merged.remove(entry.getKey());
                    }
                }
                ("GET".equals(method) ? queryParams : bodyParams).putAll(merged);
            }
            resolveMap(pathParams, variables);
            resolveMap(queryParams, variables);
            resolveMap(headerParams, variables);
            resolveMap(cookieParams, variables);
            resolveMap(bodyParams, variables);
            bodyValue = resolveValue(bodyValue, variables);
            applyAuthenticationParameters(api, variables, queryParams, headerParams, cookieParams);

            for (var entry : pathParams.entrySet()) {
                url = url.replace("{" + entry.getKey() + "}", encodePath(String.valueOf(entry.getValue())));
            }
            if (url.matches(".*\\{[^/{}]+}.*")) {
                throw new BusinessException(400, "路径参数未填写完整");
            }
            String query = queryParams.entrySet().stream()
                    .map(entry -> encode(entry.getKey()) + "=" + encode(String.valueOf(entry.getValue())))
                    .reduce((left, right) -> left + "&" + right).orElse("");
            String finalUrl = url + (query.isEmpty() ? "" : (url.contains("?") ? "&" : "?") + query);
            URI uri = URI.create(autoEncodeUrl(finalUrl, !"DISABLED".equalsIgnoreCase(
                    String.valueOf(settings.getOrDefault("urlAutoEncode", "PROJECT")))));
            Map<String, Object> effectiveCookies = new LinkedHashMap<>();
            if (globalCookiesEnabled) {
                String requestHost = uri.getHost();
                globalCookies.forEach((name, value) -> {
                    String domain = String.valueOf(globalCookieDomains.getOrDefault(name, ""));
                    if (cookieDomainMatches(requestHost, domain)) effectiveCookies.put(name, value);
                });
            }
            effectiveCookies.putAll(cookieParams);
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri);
            if ("GET".equals(method)) {
                builder.GET();
            } else {
                applyBody(builder, method, bodyType, bodyValue, bodyParams);
            }
            headerParams.forEach((name, value) -> {
                if (allowedHeader(name) && value != null) builder.setHeader(name, String.valueOf(value));
            });
            if (!effectiveCookies.isEmpty()) {
                builder.setHeader("Cookie", effectiveCookies.entrySet().stream()
                        .map(entry -> entry.getKey() + "=" + String.valueOf(entry.getValue()))
                        .reduce((left, right) -> left + "; " + right).orElse(""));
            }
            builder.timeout(Duration.ofMillis(api.getTimeout() == null ? 5000 : api.getTimeout()));
            applyAuthentication(builder, api, variables, settings);
            HttpRequest request = builder.build();
            long requestStarted = System.nanoTime();
            HttpResponse<String> response = selectClient(settings).send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            long requestCost = (System.nanoTime() - requestStarted) / 1_000_000;
            List<Map<String, Object>> assertions = new ArrayList<>();
            evaluateContract(configured, dynamic, response, requestCost, assertions);
            List<Map<String, Object>> operationResults = executePostOperations(
                    configured, dynamic, response, requestCost, variables, assertions);
            operationResults.addAll(0, preOperationResults);
            Map<String, Object> requestDetails = requestDetails(request, bodyType, bodyValue, bodyParams);
            return new HttpResult(response.statusCode(), response.body(), response.headers().map(),
                    requestDetails, variables, assertions, operationResults);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException("调用厂商接口失败: " + e.getMessage());
        }
    }

    private void applyAuthentication(HttpRequest.Builder builder, ApiInterfaceEntity api,
                                     Map<String, Object> variables, Map<String, Object> settings) {
        Map<String, Object> auth = readMap(api.getAuthConfig());
        resolveMap(auth, variables);
        switch (api.getAuthType().toUpperCase()) {
            case "BASIC" -> {
                String value = auth.getOrDefault("username", "") + ":" + auth.getOrDefault("password", "");
                builder.setHeader("Authorization", "Basic " +
                        Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8)));
            }
            case "TOKEN" -> builder.setHeader(
                    String.valueOf(auth.getOrDefault("headerName", "Authorization")),
                    String.valueOf(auth.getOrDefault("prefix", "Bearer ")) + auth.getOrDefault("token", ""));
            case "BEARER", "JWT_BEARER" -> builder.setHeader(
                    String.valueOf(auth.getOrDefault("headerName", "Authorization")),
                    String.valueOf(auth.getOrDefault("prefix", "Bearer ")) + auth.getOrDefault("token", ""));
            case "OAUTH2" -> builder.setHeader(
                    String.valueOf(auth.getOrDefault("headerName", "Authorization")),
                    String.valueOf(auth.getOrDefault("prefix", "Bearer "))
                            + resolveOAuth2Token(auth, settings));
            case "AK_SK" -> {
                builder.setHeader(String.valueOf(auth.getOrDefault("akHeader", "X-Access-Key")),
                        String.valueOf(auth.getOrDefault("accessKey", "")));
                builder.setHeader(String.valueOf(auth.getOrDefault("skHeader", "X-Secret-Key")),
                        String.valueOf(auth.getOrDefault("secretKey", "")));
            }
            case "API_KEY", "NONE", "INHERIT" -> { }
            default -> throw new BusinessException(400, "暂不支持的鉴权类型: " + api.getAuthType());
        }
    }

    private String resolveOAuth2Token(Map<String, Object> auth, Map<String, Object> settings) {
        String directToken = String.valueOf(auth.getOrDefault("token", "")).trim();
        if (StringUtils.hasText(directToken)) return directToken;
        String tokenUrl = String.valueOf(auth.getOrDefault("tokenUrl", "")).trim();
        if (!StringUtils.hasText(tokenUrl)) {
            throw new BusinessException(400, "OAuth 2.0 未配置 Access Token 或 Token URL");
        }
        String grantType = String.valueOf(auth.getOrDefault("grantType", "client_credentials"));
        String clientId = String.valueOf(auth.getOrDefault("clientId", ""));
        String cacheKey = tokenUrl + "|" + grantType + "|" + clientId + "|"
                + auth.getOrDefault("scope", "") + "|" + auth.getOrDefault("audience", "");
        CachedToken cached = oauthTokenCache.get(cacheKey);
        if (cached != null && cached.expiresAtEpochSecond() > Instant.now().getEpochSecond() + 15) {
            return cached.token();
        }
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("grant_type", grantType);
        if (!"BASIC".equalsIgnoreCase(String.valueOf(auth.getOrDefault("clientAuth", "BODY")))) {
            if (StringUtils.hasText(clientId)) form.put("client_id", clientId);
            if (StringUtils.hasText(String.valueOf(auth.getOrDefault("clientSecret", "")))) {
                form.put("client_secret", auth.get("clientSecret"));
            }
        }
        putIfText(form, "scope", auth.get("scope"));
        putIfText(form, "audience", auth.get("audience"));
        putIfText(form, "username", auth.get("username"));
        putIfText(form, "password", auth.get("password"));
        putIfText(form, "refresh_token", auth.get("refreshToken"));
        try {
            HttpRequest.Builder tokenRequest = HttpRequest.newBuilder(URI.create(tokenUrl))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(formEncoded(form)));
            if ("BASIC".equalsIgnoreCase(String.valueOf(auth.getOrDefault("clientAuth", "BODY")))) {
                String credentials = clientId + ":" + auth.getOrDefault("clientSecret", "");
                tokenRequest.header("Authorization", "Basic " + Base64.getEncoder()
                        .encodeToString(credentials.getBytes(StandardCharsets.UTF_8)));
            }
            HttpResponse<String> response = selectClient(settings).send(
                    tokenRequest.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new BusinessException(400, "OAuth 2.0 获取令牌失败，HTTP " + response.statusCode());
            }
            Map<String, Object> tokenResponse = objectMapper.readValue(
                    response.body(), new TypeReference<>() {});
            String tokenField = String.valueOf(auth.getOrDefault("tokenField", "access_token"));
            String token = String.valueOf(tokenResponse.getOrDefault(tokenField, "")).trim();
            if (!StringUtils.hasText(token)) throw new BusinessException(400, "OAuth 2.0 响应中没有 " + tokenField);
            long expiresIn = parseLong(tokenResponse.get("expires_in"), 300);
            oauthTokenCache.put(cacheKey, new CachedToken(token,
                    Instant.now().getEpochSecond() + Math.max(30, expiresIn)));
            return token;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(400, "OAuth 2.0 获取令牌失败: " + e.getMessage());
        }
    }

    private void putIfText(Map<String, Object> target, String name, Object value) {
        if (value != null && StringUtils.hasText(String.valueOf(value))) target.put(name, value);
    }

    private void applyAuthenticationParameters(
            ApiInterfaceEntity api, Map<String, Object> variables,
            Map<String, Object> queryParams, Map<String, Object> headerParams,
            Map<String, Object> cookieParams) {
        if (!"API_KEY".equalsIgnoreCase(api.getAuthType())) return;
        Map<String, Object> auth = readMap(api.getAuthConfig());
        resolveMap(auth, variables);
        String name = String.valueOf(auth.getOrDefault("name",
                auth.getOrDefault("headerName", "X-API-Key")));
        String value = String.valueOf(auth.getOrDefault("token", ""));
        String placement = String.valueOf(auth.getOrDefault("placement", "HEADER")).toUpperCase();
        switch (placement) {
            case "QUERY" -> queryParams.put(name, value);
            case "COOKIE" -> cookieParams.put(name, value);
            default -> headerParams.put(name, value);
        }
    }

    private Map<String, Object> readMap(String json) {
        if (!StringUtils.hasText(json)) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            throw new BusinessException(400, "JSON 配置格式不正确");
        }
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private String encodePath(String value) {
        return encode(value).replace("+", "%20");
    }

    private boolean structured(Map<String, Object> params) {
        return params.keySet().stream().anyMatch(key -> key.startsWith("__"));
    }

    private void mergeSection(Map<String, Object> target, Map<String, Object> configured,
                              Map<String, Object> dynamic, String section) {
        target.putAll(asMap(configured.get(section)));
        target.putAll(asMap(dynamic.get(section)));
    }

    private Map<String, Object> section(Map<String, Object> configured,
                                        Map<String, Object> dynamic, String name) {
        Map<String, Object> result = new LinkedHashMap<>(asMap(configured.get(name)));
        result.putAll(asMap(dynamic.get(name)));
        return result;
    }

    private Map<String, Object> asMap(Object value) {
        if (!(value instanceof Map<?, ?> map)) return Map.of();
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((key, item) -> result.put(String.valueOf(key), item));
        return result;
    }

    private boolean allowedHeader(String name) {
        String normalized = name == null ? "" : name.trim().toLowerCase();
        return !normalized.isEmpty()
                && !List.of("host", "content-length", "connection", "cookie").contains(normalized);
    }

    private boolean cookieDomainMatches(String requestHost, String configuredDomain) {
        if (!StringUtils.hasText(configuredDomain)) return true;
        if (!StringUtils.hasText(requestHost)) return false;
        String domain = configuredDomain.trim().toLowerCase();
        domain = domain.replaceFirst("^https?://", "").replaceAll("/.*$", "");
        while (domain.startsWith(".")) domain = domain.substring(1);
        String host = requestHost.toLowerCase();
        return host.equals(domain) || host.endsWith("." + domain);
    }

    private void resolveMap(Map<String, Object> values, Map<String, Object> variables) {
        values.replaceAll((key, value) -> resolveValue(value, variables));
    }

    private Object resolveValue(Object value, Map<String, Object> variables) {
        if (value instanceof String text) return replaceDynamicValues(replaceVariables(text, variables));
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> resolved = new LinkedHashMap<>();
            map.forEach((key, item) -> resolved.put(String.valueOf(key), resolveValue(item, variables)));
            return resolved;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(item -> resolveValue(item, variables)).toList();
        }
        return value;
    }

    private String replaceVariables(String text, Map<String, Object> variables) {
        if (text == null || variables.isEmpty()) return text;
        String result = text;
        for (var entry : variables.entrySet()) {
            result = result.replace("{{" + entry.getKey() + "}}",
                    entry.getValue() == null ? "" : String.valueOf(entry.getValue()));
        }
        return result;
    }

    private String replaceDynamicValues(String text) {
        if (text == null || !text.contains("{{$")) return text;
        return text
                .replace("{{$timestamp}}", String.valueOf(Instant.now().getEpochSecond()))
                .replace("{{$isoTimestamp}}", Instant.now().toString())
                .replace("{{$uuid}}", UUID.randomUUID().toString())
                .replace("{{$randomInt}}", String.valueOf(ThreadLocalRandom.current().nextInt(0, 1001)))
                .replace("{{$randomString}}", randomString(12))
                .replace("{{$date}}", LocalDate.now().toString());
    }

    private String randomString(int length) {
        String alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        StringBuilder value = new StringBuilder(length);
        for (int index = 0; index < length; index++) {
            value.append(alphabet.charAt(ThreadLocalRandom.current().nextInt(alphabet.length())));
        }
        return value.toString();
    }

    private Map<String, Object> settings(Map<String, Object> configured, Map<String, Object> dynamic) {
        Object value = dynamic.containsKey("__settings")
                ? dynamic.get("__settings") : configured.get("__settings");
        return asMap(value);
    }

    private HttpClient selectClient(Map<String, Object> settings) {
        boolean sslVerify = booleanSetting(settings, "sslVerify", false);
        boolean followRedirects = booleanSetting(settings, "followRedirects", true);
        if (sslVerify) return followRedirects ? redirectClient : standardClient;
        return followRedirects ? insecureRedirectClient : insecureClient;
    }

    private boolean booleanSetting(Map<String, Object> settings, String name, boolean fallback) {
        Object value = settings.get(name);
        return value == null ? fallback : Boolean.parseBoolean(String.valueOf(value));
    }

    private String autoEncodeUrl(String url, boolean enabled) {
        if (!enabled) return url;
        StringBuilder encoded = new StringBuilder();
        url.codePoints().forEach(codePoint -> {
            if (codePoint > 32 && codePoint < 127) {
                encoded.appendCodePoint(codePoint);
            } else {
                encoded.append(URLEncoder.encode(new String(Character.toChars(codePoint)), StandardCharsets.UTF_8)
                        .replace("+", "%20"));
            }
        });
        return encoded.toString();
    }

    private static HttpClient createClient(boolean followRedirects, boolean sslVerify) {
        HttpClient.Builder builder = HttpClient.newBuilder()
                .followRedirects(followRedirects ? HttpClient.Redirect.NORMAL : HttpClient.Redirect.NEVER);
        if (!sslVerify) {
            try {
                TrustManager[] trustAll = {new X509TrustManager() {
                    @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                    @Override public void checkClientTrusted(X509Certificate[] chain, String authType) { }
                    @Override public void checkServerTrusted(X509Certificate[] chain, String authType) { }
                }};
                SSLContext context = SSLContext.getInstance("TLS");
                context.init(null, trustAll, new SecureRandom());
                SSLParameters parameters = new SSLParameters();
                parameters.setEndpointIdentificationAlgorithm("");
                builder.sslContext(context).sslParameters(parameters);
            } catch (Exception e) {
                throw new IllegalStateException("初始化调试 SSL 客户端失败", e);
            }
        }
        return builder.build();
    }

    private List<Map<String, Object>> executePreOperations(
            Map<String, Object> configured, Map<String, Object> dynamic,
            Map<String, Object> variables) {
        Object value = dynamic.containsKey("__preOperations")
                ? dynamic.get("__preOperations") : configured.get("__preOperations");
        List<Map<String, Object>> results = new ArrayList<>();
        if (!(value instanceof List<?> operations)) return results;
        for (Object item : operations) {
            if (!(item instanceof Map<?, ?> operation)) continue;
            Object enabledValue = operation.get("enabled");
            if (enabledValue != null && !Boolean.parseBoolean(String.valueOf(enabledValue))) continue;
            Map<String, Object> resolved = asMap(resolveValue(operation, variables));
            String type = String.valueOf(resolved.get("type")).toUpperCase();
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("type", type);
            result.put("phase", "PRE");
            try {
                switch (type) {
                    case "WAIT" -> {
                        waitFor(parseDelay(resolved.get("delayMs")));
                        result.put("status", "SUCCESS");
                    }
                    case "SCRIPT", "SCRIPT_LIBRARY" -> {
                        ApiDebugScriptExecutor.ScriptResult scriptResult = scriptExecutor.execute(
                                String.valueOf(resolved.getOrDefault("content", "")),
                                variables, dynamic, Map.of());
                        variables.clear();
                        variables.putAll(scriptResult.variables());
                        result.put("status", "SUCCESS");
                        result.put("logs", scriptResult.logs());
                    }
                    case "DATABASE" -> result.putAll(databaseExecutor.execute(resolved, variables));
                    case "IMPORT_API" -> {
                        result.put("status", "SKIPPED");
                        result.put("message", "导入操作已在保存配置时合并");
                    }
                    default -> {
                        result.put("status", "SKIPPED");
                        result.put("message", "不支持的前置操作");
                    }
                }
            } catch (Exception e) {
                result.put("status", "FAILED");
                result.put("message", e.getMessage());
            }
            results.add(result);
        }
        return results;
    }

    private List<Map<String, Object>> executePostOperations(
            Map<String, Object> configured, Map<String, Object> dynamic,
            HttpResponse<String> response, long requestCost, Map<String, Object> variables,
            List<Map<String, Object>> assertions) {
        Object value = dynamic.containsKey("__postOperations")
                ? dynamic.get("__postOperations") : configured.get("__postOperations");
        List<Map<String, Object>> results = new ArrayList<>();
        if (!(value instanceof List<?> operations)) return results;
        for (Object item : operations) {
            if (!(item instanceof Map<?, ?> operation) || !operationEnabled(operation)) continue;
            String type = String.valueOf(operation.get("type")).toUpperCase();
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("type", type);
            result.put("phase", "POST");
            try {
                switch (type) {
                    case "WAIT" -> {
                        waitFor(parseDelay(operation.get("delayMs")));
                        result.put("status", "SUCCESS");
                    }
                    case "EXTRACT" -> {
                        String name = String.valueOf(operation.get("variableName"));
                        String expression = String.valueOf(operation.get("expression"));
                        if (!StringUtils.hasText(name) || !StringUtils.hasText(expression)) {
                            throw new IllegalArgumentException("变量名称和 JSONPath 不能为空");
                        }
                        Object extracted = JsonPath.read(response.body(), expression);
                        variables.put(name, extracted);
                        result.put("status", "SUCCESS");
                        result.put("variable", name);
                        result.put("value", extracted);
                    }
                    case "ASSERT" -> {
                        Map<String, Object> assertion = evaluateAssertion(operation, response, requestCost);
                        assertions.add(assertion);
                        result.putAll(assertion);
                    }
                    case "DATABASE" -> result.putAll(databaseExecutor.execute(
                            asMap(resolveValue(operation, variables)), variables));
                    case "SCRIPT", "SCRIPT_LIBRARY" -> {
                        Map<String, Object> responseContext = new LinkedHashMap<>();
                        responseContext.put("status", response.statusCode());
                        responseContext.put("body", response.body());
                        responseContext.put("headers", response.headers().map());
                        ApiDebugScriptExecutor.ScriptResult scriptResult = scriptExecutor.execute(
                                String.valueOf(operation.get("content")), variables, dynamic, responseContext);
                        variables.clear();
                        variables.putAll(scriptResult.variables());
                        assertions.addAll(scriptResult.assertions());
                        result.put("status", scriptResult.assertions().stream()
                                .allMatch(assertion -> Boolean.TRUE.equals(assertion.get("passed")))
                                ? "SUCCESS" : "FAILED");
                        result.put("logs", scriptResult.logs());
                        result.put("tests", scriptResult.assertions());
                    }
                    default -> {
                        result.put("status", "SKIPPED");
                        result.put("message", "不支持的后置操作");
                    }
                }
            } catch (Exception e) {
                result.put("status", "FAILED");
                result.put("message", e.getMessage());
                if ("ASSERT".equals(type)) {
                    Map<String, Object> assertion = new LinkedHashMap<>(result);
                    assertion.put("passed", false);
                    assertions.add(assertion);
                }
            }
            results.add(result);
        }
        return results;
    }

    private void evaluateContract(Map<String, Object> configured, Map<String, Object> dynamic,
                                  HttpResponse<String> response, long requestCost,
                                  List<Map<String, Object>> assertions) {
        Map<String, Object> contract = section(configured, dynamic, "__contract");
        if (!Boolean.parseBoolean(String.valueOf(contract.getOrDefault("enabled", false)))) return;
        String expected = String.valueOf(contract.getOrDefault("expectedStatus", "200"));
        boolean passed = "2xx".equalsIgnoreCase(expected)
                ? response.statusCode() >= 200 && response.statusCode() < 300
                : String.valueOf(response.statusCode()).equals(expected);
        Map<String, Object> assertion = new LinkedHashMap<>();
        assertion.put("type", "CONTRACT");
        assertion.put("source", "STATUS");
        assertion.put("operator", "2xx".equalsIgnoreCase(expected) ? "STATUS_RANGE" : "EQUALS");
        assertion.put("expected", expected);
        assertion.put("actual", response.statusCode());
        assertion.put("passed", passed);
        assertion.put("status", passed ? "SUCCESS" : "FAILED");
        assertions.add(assertion);

        long maxResponseTime = parseLong(contract.get("maxResponseTimeMs"), 0);
        if (maxResponseTime > 0) {
            boolean timePassed = requestCost <= maxResponseTime;
            Map<String, Object> timeAssertion = new LinkedHashMap<>();
            timeAssertion.put("type", "CONTRACT");
            timeAssertion.put("source", "TIME");
            timeAssertion.put("operator", "LESS_THAN_OR_EQUALS");
            timeAssertion.put("expected", maxResponseTime);
            timeAssertion.put("actual", requestCost);
            timeAssertion.put("passed", timePassed);
            timeAssertion.put("status", timePassed ? "SUCCESS" : "FAILED");
            assertions.add(timeAssertion);
        }

        String expectedContentType = String.valueOf(contract.getOrDefault("expectedContentType", "")).trim();
        if (StringUtils.hasText(expectedContentType)) {
            String actualContentType = response.headers().firstValue("Content-Type").orElse("");
            boolean contentTypePassed = actualContentType.toLowerCase()
                    .contains(expectedContentType.toLowerCase());
            Map<String, Object> contentTypeAssertion = new LinkedHashMap<>();
            contentTypeAssertion.put("type", "CONTRACT");
            contentTypeAssertion.put("source", "HEADER");
            contentTypeAssertion.put("expression", "Content-Type");
            contentTypeAssertion.put("operator", "CONTAINS");
            contentTypeAssertion.put("expected", expectedContentType);
            contentTypeAssertion.put("actual", actualContentType);
            contentTypeAssertion.put("passed", contentTypePassed);
            contentTypeAssertion.put("status", contentTypePassed ? "SUCCESS" : "FAILED");
            assertions.add(contentTypeAssertion);
        }
    }

    private long parseLong(Object value, long fallback) {
        if (value == null || !StringUtils.hasText(String.valueOf(value))) return fallback;
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private Map<String, Object> evaluateAssertion(
            Map<?, ?> operation, HttpResponse<String> response, long requestCost) {
        String source = String.valueOf(operation.get("source")).toUpperCase();
        String expression = String.valueOf(operation.get("expression"));
        Object actual = switch (source) {
            case "BODY" -> JsonPath.read(response.body(), expression);
            case "HEADER" -> response.headers().firstValue(expression).orElse(null);
            case "TIME" -> requestCost;
            default -> response.statusCode();
        };
        String operator = String.valueOf(operation.get("operator")).toUpperCase();
        String expected = String.valueOf(operation.get("expected"));
        boolean passed = switch (operator) {
            case "NOT_EQUALS" -> !String.valueOf(actual).equals(expected);
            case "CONTAINS" -> String.valueOf(actual).contains(expected);
            case "EXISTS" -> actual != null;
            case "LESS_THAN" -> number(actual) < number(expected);
            case "GREATER_THAN" -> number(actual) > number(expected);
            default -> String.valueOf(actual).equals(expected);
        };
        Map<String, Object> assertion = new LinkedHashMap<>();
        assertion.put("type", "ASSERT");
        assertion.put("source", source);
        assertion.put("expression", expression);
        assertion.put("operator", operator);
        assertion.put("expected", expected);
        assertion.put("actual", actual);
        assertion.put("passed", passed);
        assertion.put("status", passed ? "SUCCESS" : "FAILED");
        return assertion;
    }

    private boolean operationEnabled(Map<?, ?> operation) {
        Object enabled = operation.get("enabled");
        return enabled == null || Boolean.parseBoolean(String.valueOf(enabled));
    }

    private double number(Object value) {
        return Double.parseDouble(String.valueOf(value));
    }

    private void waitFor(long delay) {
        if (delay == 0) return;
        try {
            Thread.sleep(delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException("等待操作已中断");
        }
    }

    private Map<String, Object> requestDetails(HttpRequest request, String bodyType,
                                               Object bodyValue, Map<String, Object> bodyParams) throws Exception {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("method", request.method());
        details.put("url", request.uri().toString());
        Map<String, List<String>> headers = new LinkedHashMap<>(request.headers().map());
        headers.replaceAll((name, values) -> List.of(maskHeader(name, values)));
        details.put("headers", headers);
        details.put("bodyType", bodyType);
        details.put("body", "BINARY".equals(bodyType) || "MSGPACK".equals(bodyType)
                ? "[binary data]" : bodyText(bodyValue, bodyParams));
        return details;
    }

    private String maskHeader(String name, List<String> values) {
        if ("authorization".equalsIgnoreCase(name) || "cookie".equalsIgnoreCase(name)
                || name.toLowerCase().contains("key") || name.toLowerCase().contains("token")) {
            return "******";
        }
        return String.join(", ", values);
    }

    private long parseDelay(Object value) {
        try {
            return Math.max(0, Math.min(10_000, Long.parseLong(String.valueOf(value))));
        } catch (NumberFormatException e) {
            throw new BusinessException(400, "前置等待时间格式不正确");
        }
    }

    private void applyBody(HttpRequest.Builder builder, String method, String bodyType,
                           Object bodyValue, Map<String, Object> bodyParams) throws Exception {
        switch (bodyType) {
            case "NONE" -> builder.method(method, HttpRequest.BodyPublishers.noBody());
            case "FORM_DATA" -> {
                String boundary = "----AegisBoundary" + System.nanoTime();
                builder.method(method, HttpRequest.BodyPublishers.ofString(multipart(bodyParams, boundary)))
                        .header("Content-Type", "multipart/form-data; boundary=" + boundary);
            }
            case "URLENCODED" -> builder.method(method, HttpRequest.BodyPublishers.ofString(formEncoded(bodyParams)))
                    .header("Content-Type", "application/x-www-form-urlencoded");
            case "XML" -> builder.method(method, HttpRequest.BodyPublishers.ofString(bodyText(bodyValue, bodyParams)))
                    .header("Content-Type", "application/xml");
            case "TEXT" -> builder.method(method, HttpRequest.BodyPublishers.ofString(bodyText(bodyValue, bodyParams)))
                    .header("Content-Type", "text/plain");
            case "GRAPHQL" -> builder.method(method, HttpRequest.BodyPublishers.ofString(bodyText(bodyValue, bodyParams)))
                    .header("Content-Type", "application/graphql");
            case "BINARY", "MSGPACK" -> {
                byte[] bytes = Base64.getDecoder().decode(bodyText(bodyValue, bodyParams));
                builder.method(method, HttpRequest.BodyPublishers.ofByteArray(bytes))
                        .header("Content-Type", "MSGPACK".equals(bodyType)
                                ? "application/msgpack" : "application/octet-stream");
            }
            default -> {
                Object jsonBody = bodyValue instanceof Map<?, ?> ? bodyParams
                        : bodyValue == null ? bodyParams : bodyValue;
                builder.method(method, HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(jsonBody)))
                        .header("Content-Type", "application/json");
            }
        }
    }

    private String formEncoded(Map<String, Object> params) {
        return params.entrySet().stream()
                .map(entry -> encode(entry.getKey()) + "=" + encode(String.valueOf(entry.getValue())))
                .reduce((left, right) -> left + "&" + right).orElse("");
    }

    private String multipart(Map<String, Object> params, String boundary) {
        StringBuilder body = new StringBuilder();
        params.forEach((key, value) -> body.append("--").append(boundary).append("\r\n")
                .append("Content-Disposition: form-data; name=\"")
                .append(key.replace("\"", "")).append("\"\r\n\r\n")
                .append(value == null ? "" : value).append("\r\n"));
        return body.append("--").append(boundary).append("--\r\n").toString();
    }

    private String bodyText(Object value, Map<String, Object> fallback) throws Exception {
        if (value instanceof String text) return text;
        return objectMapper.writeValueAsString(value == null ? fallback : value);
    }

    public record HttpResult(int statusCode, String body, Map<String, List<String>> headers,
                             Map<String, Object> request, Map<String, Object> variables,
                             List<Map<String, Object>> assertions,
                             List<Map<String, Object>> operationResults) {
        public boolean successful() {
            return statusCode >= 200 && statusCode < 300;
        }
    }

    private record CachedToken(String token, long expiresAtEpochSecond) {
    }
}
