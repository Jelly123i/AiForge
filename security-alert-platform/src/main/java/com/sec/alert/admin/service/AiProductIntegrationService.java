package com.sec.alert.admin.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sec.alert.apimgr.entity.ApiDocumentParseResult;
import com.sec.alert.apimgr.service.AiDocumentParseProgressService;
import com.sec.alert.core.common.BusinessException;
import com.sec.alert.core.config.SensitiveConfigCipher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.jsoup.Jsoup;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Slf4j
public class AiProductIntegrationService {
    private static final String MASK = "******";
    private final ObjectMapper objectMapper;
    private final SensitiveConfigCipher cipher;
    private final AiDocumentParseProgressService progressService;

    @Value("${platform.maintenance.data-dir:data/maintenance}")
    private String dataDir;

    public Map<String, Object> publicConfig() {
        Map<String, Object> stored = storedConfig();
        String key = cipher.decrypt(String.valueOf(stored.getOrDefault("apiKey", "")));
        stored.remove("apiKey");
        stored.put("apiKey", StringUtils.hasText(key) ? MASK : "");
        stored.put("configured", StringUtils.hasText(key)
                && StringUtils.hasText(String.valueOf(stored.get("baseUrl")))
                && StringUtils.hasText(String.valueOf(stored.get("model"))));
        return stored;
    }

    public Map<String, Object> saveConfig(Map<String, Object> input) {
        Map<String, Object> current = storedConfig();
        Map<String, Object> next = defaults();
        next.putAll(input);
        String inputKey = String.valueOf(input.getOrDefault("apiKey", ""));
        if (!StringUtils.hasText(inputKey) || MASK.equals(inputKey)) {
            next.put("apiKey", current.getOrDefault("apiKey", ""));
        } else {
            next.put("apiKey", cipher.encrypt(inputKey.trim()));
        }
        validateConfig(next, false);
        writeConfig(next);
        return publicConfig();
    }

    public Map<String, Object> testConnection() {
        long started = System.currentTimeMillis();
        String response = complete("请仅回复：连接成功", false);
        return Map.of(
                "success", true,
                "model", String.valueOf(storedConfig().get("model")),
                "latencyMs", System.currentTimeMillis() - started,
                "response", response.length() > 100 ? response.substring(0, 100) : response
        );
    }

    public boolean enabled() {
        Map<String, Object> config = storedConfig();
        return Boolean.parseBoolean(String.valueOf(config.get("enabled")))
                && StringUtils.hasText(cipher.decrypt(String.valueOf(config.getOrDefault("apiKey", ""))))
                && StringUtils.hasText(String.valueOf(config.get("model")));
    }

    public Optional<ApiDocumentParseResult> parseDocument(MultipartFile file, String vendor,
                                                           String productType, String baseUrl, String jobId) {
        if (!enabled()) return Optional.empty();
        progressService.update(jobId, 8, "正在提取文档文本…", 0, 0);
        String text = extractText(file);
        if (!StringUtils.hasText(text)) throw new BusinessException(400, "文档未包含可供 AI 解析的文本");
        Map<String, Object> config = storedConfig();
        int maxChars = number(config.get("maxInputChars"), 60000);
        List<String> chunks = splitText(text, maxChars);
        progressService.update(jobId, 15, "文档读取完成，准备分段调用 AI…", 0, chunks.size());
        log.info("AI document parse started: file={}, model={}, documentChars={}, chunks={}",
                file.getOriginalFilename(), config.get("model"), text.length(), chunks.size());

        ApiDocumentParseResult aggregate = new ApiDocumentParseResult();
        aggregate.setFileName(Objects.requireNonNullElse(file.getOriginalFilename(), "document"));
        aggregate.setDocumentType("AI · " + String.valueOf(config.get("model")));
        Map<String, ApiDocumentParseResult.ApiCandidate> candidates = new LinkedHashMap<>();
        for (int index = 0; index < chunks.size(); index++) {
            int startedPercentage = 15 + (int) Math.floor(index * 72.0 / chunks.size());
            progressService.update(jobId, startedPercentage,
                    "AI 正在解读第 " + (index + 1) + "/" + chunks.size() + " 个文档分段…",
                    index, chunks.size());
            ApiDocumentParseResult batch = parseBatch(chunks.get(index), index + 1, chunks.size(),
                    vendor, productType, baseUrl, config, file.getOriginalFilename());
            if (!StringUtils.hasText(aggregate.getVendor()) && StringUtils.hasText(batch.getVendor())) {
                aggregate.setVendor(batch.getVendor());
            }
            if (!StringUtils.hasText(aggregate.getProductType()) && StringUtils.hasText(batch.getProductType())) {
                aggregate.setProductType(batch.getProductType());
            }
            if (!StringUtils.hasText(aggregate.getBaseUrl()) && StringUtils.hasText(batch.getBaseUrl())) {
                aggregate.setBaseUrl(batch.getBaseUrl());
            }
            if (batch.getWarnings() != null) aggregate.getWarnings().addAll(batch.getWarnings());
            if (batch.getInterfaces() == null) continue;
            for (ApiDocumentParseResult.ApiCandidate candidate : batch.getInterfaces()) {
                candidate.setSource("AI · " + config.get("model") + " · 分段 " + (index + 1));
                String key = Objects.requireNonNullElse(candidate.getRequestMethod(), "") + "|"
                        + Objects.requireNonNullElse(candidate.getRequestUrl(), "");
                ApiDocumentParseResult.ApiCandidate current = candidates.get(key);
                if (current == null || Objects.requireNonNullElse(candidate.getConfidence(), 0)
                        > Objects.requireNonNullElse(current.getConfidence(), 0)) {
                    candidates.put(key, candidate);
                }
            }
            int completedPercentage = 15 + (int) Math.floor((index + 1) * 72.0 / chunks.size());
            progressService.update(jobId, completedPercentage,
                    "AI 已完成 " + (index + 1) + "/" + chunks.size() + " 个文档分段",
                    index + 1, chunks.size());
        }
        progressService.update(jobId, 90, "正在合并并去重 AI 识别结果…", chunks.size(), chunks.size());
        aggregate.setInterfaces(new ArrayList<>(candidates.values()));
        int confidence = (int) aggregate.getInterfaces().stream()
                .mapToInt(candidate -> Objects.requireNonNullElse(candidate.getConfidence(), 70))
                .average().orElse(0);
        aggregate.setConfidence(confidence);
        aggregate.getWarnings().add("文档由 AI 分 " + chunks.size() + " 段解析并合并去重，未使用本地规则");
        aggregate.getWarnings().add("接口结构由 AI 解读生成，导入前请核对请求参数、鉴权和响应映射");
        log.info("AI document parse completed: file={}, model={}, chunks={}, interfaces={}",
                file.getOriginalFilename(), config.get("model"), chunks.size(), aggregate.getInterfaces().size());
        return Optional.of(aggregate);
    }

    private ApiDocumentParseResult parseBatch(String text, int batchNumber, int batchCount,
                                               String vendor, String productType, String baseUrl,
                                               Map<String, Object> config, String fileName) {
        String prompt = """
                你是安全产品 API 接口文档解析器。当前内容是完整文档的第 %d/%d 段。
                请识别本段出现的全部 API 接口并转换为平台标准 JSON，只输出 JSON，不要 Markdown。
                顶层字段必须为：
                {"vendor":"","productType":"","baseUrl":"","confidence":0,"warnings":[],
                 "interfaces":[{"apiName":"","apiCode":"","requestMethod":"GET","requestUrl":"",
                 "authType":"NONE","authConfig":"{}","requestParams":"{}","responseMapping":"{}",
                 "rateLimit":10,"timeout":5000,"status":1,"confidence":0,"source":"AI"}]}
                规则：
                1. requestMethod 仅允许 GET、POST、PUT；
                2. apiCode 使用大写字母、数字和下划线且在文档内唯一；
                3. 未确定的鉴权类型使用 NONE，JSON 对象字段使用 JSON 字符串；
                4. 不臆造文档中没有的接口；无法确认的内容写入 warnings；
                5. 产品类型优先使用 WAF、IDS、DB_AUDIT、EDR、SCAN，否则保留文档原值。
                6. 逐页检查本段中的接口标题、请求方法、URL、参数和响应字段，不要因为这是文档中间段而返回空数组；
                7. 如果本段确实没有任何 API 定义，interfaces 才允许为空。
                8. 必须识别每个接口需要的全部请求参数，并按位置写入 requestParams。requestParams 必须是 JSON 字符串，
                   字符串内容固定为 {"__path":{},"__query":{},"__headers":{},"__bodyType":"JSON","__body":{}}；
                   URL 中的 {id} 等变量写入 __path，查询参数写入 __query，非鉴权请求头写入 __headers，
                   JSON 请求体按原有嵌套结构写入 __body。
                9. 参数优先使用文档给出的 example、default 或示例请求值；没有示例时按类型提供可编辑初值：
                   字符串为 ""、整数为 0、布尔值为 false、数组为 []、对象为 {}。不得省略 required 参数。
                10. AccessToken、Authorization、Cookie 等鉴权密钥不要写入 requestParams，统一由平台 authConfig 管理。
                11. __bodyType 仅允许 NONE、FORM_DATA、URLENCODED、JSON、XML、TEXT、BINARY、GRAPHQL、MSGPACK；
                    根据文档声明的 Content-Type 选择，没有请求体时使用 NONE。FORM_DATA 和 URLENCODED 的 __body 使用对象，
                    XML、TEXT、GRAPHQL 使用字符串，BINARY 和 MSGPACK 使用 Base64 字符串。

                已知元数据：
                厂商：%s
                产品类型：%s
                基础地址：%s

                文档内容：
                %s
                """.formatted(batchNumber, batchCount, value(vendor), value(productType), value(baseUrl), text);
        String content = complete(prompt, true);
        try {
            String json = stripCodeFence(content);
            ApiDocumentParseResult result = objectMapper.readValue(json, ApiDocumentParseResult.class);
            if (result.getWarnings() == null) result.setWarnings(new java.util.ArrayList<>());
            if (result.getInterfaces() == null) result.setInterfaces(new ArrayList<>());
            log.info("AI document batch completed: file={}, model={}, batch={}/{}, interfaces={}",
                    fileName, config.get("model"), batchNumber, batchCount, result.getInterfaces().size());
            return result;
        } catch (Exception error) {
            log.warn("AI document batch rejected: file={}, model={}, batch={}/{}, responseChars={}, reason={}",
                    fileName, config.get("model"), batchNumber, batchCount, content.length(), error.getMessage());
            throw new BusinessException(502, "AI 第 " + batchNumber + "/" + batchCount
                    + " 段返回内容不符合平台接口结构：" + error.getMessage());
        }
    }

    private List<String> splitText(String text, int maxChars) {
        if (text.length() <= maxChars) return List.of(text);
        List<String> chunks = new ArrayList<>();
        int overlap = Math.min(1000, Math.max(200, maxChars / 20));
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + maxChars);
            if (end < text.length()) {
                int lineBreak = text.lastIndexOf('\n', end);
                if (lineBreak > start + maxChars / 2) end = lineBreak;
            }
            chunks.add(text.substring(start, end));
            if (end >= text.length()) break;
            start = Math.max(start + 1, end - overlap);
        }
        return chunks;
    }

    private String complete(String prompt, boolean jsonMode) {
        Map<String, Object> config = storedConfig();
        validateConfig(config, true);
        String baseUrl = String.valueOf(config.get("baseUrl")).replaceAll("/+$", "");
        String endpoint = baseUrl.endsWith("/chat/completions") ? baseUrl : baseUrl + "/chat/completions";
        String apiKey = cipher.decrypt(String.valueOf(config.get("apiKey")));
        int timeout = number(config.get("timeoutSeconds"), 60);
        Map<String, Object> requestBody = new LinkedHashMap<>();
        requestBody.put("model", config.get("model"));
        requestBody.put("temperature", decimal(config.get("temperature"), 0.1));
        if (jsonMode) {
            requestBody.put("response_format", Map.of("type", "json_object"));
            requestBody.put("max_tokens", 65536);
            if (baseUrl.contains("api.deepseek.com")) {
                requestBody.put("thinking", Map.of("type", "disabled"));
            }
        }
        requestBody.put("messages", List.of(
                Map.of("role", "system", "content", "你是严谨的安全产品接口文档结构化解析助手。"),
                Map.of("role", "user", "content", prompt)
        ));
        try {
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(Math.min(timeout, 30))).build();
            HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(timeout))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(requestBody)))
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new BusinessException(502, "AI 服务响应异常（HTTP " + response.statusCode() + "）");
            }
            JsonNode root = objectMapper.readTree(response.body());
            String content = root.path("choices").path(0).path("message").path("content").asText();
            if (!StringUtils.hasText(content)) throw new BusinessException(502, "AI 服务未返回有效内容");
            String finishReason = root.path("choices").path(0).path("finish_reason").asText();
            if ("length".equalsIgnoreCase(finishReason)) {
                throw new BusinessException(502, "AI 输出达到长度上限，结果不完整");
            }
            return content;
        } catch (BusinessException error) {
            throw error;
        } catch (Exception error) {
            throw new BusinessException(502, "AI 服务调用失败：" + error.getMessage());
        }
    }

    private String extractText(MultipartFile file) {
        String fileName = Objects.requireNonNullElse(file.getOriginalFilename(), "document");
        String extension = extension(fileName);
        try {
            return switch (extension) {
                case "json", "yaml", "yml" -> new String(file.getBytes(), StandardCharsets.UTF_8);
                case "html", "htm" -> Jsoup.parse(new String(file.getBytes(), StandardCharsets.UTF_8)).text();
                case "docx" -> {
                    StringBuilder text = new StringBuilder();
                    try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(file.getBytes()))) {
                        document.getParagraphs().forEach(paragraph -> text.append(paragraph.getText()).append('\n'));
                        document.getTables().forEach(table -> table.getRows().forEach(row ->
                                text.append(row.getTableCells().stream().map(cell -> cell.getText().trim())
                                        .reduce((left, right) -> left + " | " + right).orElse("")).append('\n')));
                    }
                    yield text.toString();
                }
                case "pdf" -> {
                    try (PDDocument document = Loader.loadPDF(file.getBytes())) {
                        PDFTextStripper stripper = new PDFTextStripper();
                        stripper.setSortByPosition(true);
                        yield stripper.getText(document);
                    }
                }
                default -> throw new BusinessException(400, "AI 解读暂不支持该文档格式");
            };
        } catch (BusinessException error) {
            throw error;
        } catch (Exception error) {
            throw new BusinessException(400, "提取文档内容失败：" + error.getMessage());
        }
    }

    private Map<String, Object> storedConfig() {
        Map<String, Object> result = defaults();
        Path file = configPath();
        if (!Files.exists(file)) return result;
        try {
            result.putAll(objectMapper.readValue(file.toFile(), new TypeReference<>() {}));
            return result;
        } catch (Exception error) {
            throw new BusinessException(500, "读取 AI 产品对接配置失败");
        }
    }

    private void writeConfig(Map<String, Object> config) {
        Path file = configPath();
        try {
            Files.createDirectories(file.getParent());
            Path temp = Files.createTempFile(file.getParent(), "ai-config-", ".tmp");
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(temp.toFile(), config);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception error) {
            throw new BusinessException(500, "保存 AI 产品对接配置失败");
        }
    }

    private void validateConfig(Map<String, Object> config, boolean requireEnabled) {
        if (requireEnabled && !Boolean.parseBoolean(String.valueOf(config.get("enabled")))) {
            throw new BusinessException(400, "AI 产品对接能力未启用");
        }
        String baseUrl = String.valueOf(config.getOrDefault("baseUrl", ""));
        if (StringUtils.hasText(baseUrl) && !(baseUrl.startsWith("https://") || baseUrl.startsWith("http://"))) {
            throw new BusinessException(400, "AI 服务地址必须使用 HTTP 或 HTTPS");
        }
        if (requireEnabled) {
            if (!StringUtils.hasText(baseUrl) || !StringUtils.hasText(String.valueOf(config.get("model")))
                    || !StringUtils.hasText(cipher.decrypt(String.valueOf(config.getOrDefault("apiKey", ""))))) {
                throw new BusinessException(400, "请完整配置 AI 服务地址、模型和 API Key");
            }
        }
        int timeout = number(config.get("timeoutSeconds"), 60);
        int maxInput = number(config.get("maxInputChars"), 60000);
        if (timeout < 10 || timeout > 300 || maxInput < 5000 || maxInput > 200000) {
            throw new BusinessException(400, "AI 超时时间或最大输入长度不合法");
        }
    }

    private Map<String, Object> defaults() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", false);
        result.put("provider", "OPENAI_COMPATIBLE");
        result.put("baseUrl", "");
        result.put("apiKey", "");
        result.put("model", "");
        result.put("timeoutSeconds", 60);
        result.put("maxInputChars", 60000);
        result.put("temperature", 0.1);
        return result;
    }

    private Path configPath() {
        return Path.of(dataDir).toAbsolutePath().normalize().resolve("ai-product-integration.json");
    }

    private String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private String stripCodeFence(String value) {
        String text = value.trim();
        if (text.startsWith("```")) text = text.replaceFirst("^```(?:json)?\\s*", "").replaceFirst("\\s*```$", "");
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        return start >= 0 && end > start ? text.substring(start, end + 1) : text;
    }

    private String value(String value) {
        return StringUtils.hasText(value) ? value : "未指定，由文档判断";
    }

    private int number(Object value, int fallback) {
        try {
            return value instanceof Number number ? number.intValue() : Integer.parseInt(String.valueOf(value));
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private double decimal(Object value, double fallback) {
        try {
            return value instanceof Number number ? number.doubleValue() : Double.parseDouble(String.valueOf(value));
        } catch (Exception ignored) {
            return fallback;
        }
    }
}
