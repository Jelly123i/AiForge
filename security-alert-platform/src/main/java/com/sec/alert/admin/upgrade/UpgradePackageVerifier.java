package com.sec.alert.admin.upgrade;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sec.alert.core.common.BusinessException;
import lombok.RequiredArgsConstructor;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

@Component
@RequiredArgsConstructor
public class UpgradePackageVerifier {
    private static final int MAX_MANIFEST_BYTES = 256 * 1024;
    private static final int MAX_SIGNATURE_BYTES = 16 * 1024;
    private static final int MAX_ZIP_ENTRIES = 8;
    private static final Pattern VERSION_PATTERN = Pattern.compile(
            "V?\\d+\\.\\d+\\.\\d+(?:\\+[A-Za-z0-9._-]+)?");
    private static final Set<String> ALLOWED_ENTRIES = Set.of(
            "manifest.json", "manifest.sig", "backend/", "backend/security-alert-platform.jar", "web.tar.gz");

    private final ObjectMapper objectMapper;
    private final UpgradeProperties properties;

    public VerifiedPackage verify(Path packageFile) {
        if (!Files.isRegularFile(packageFile)) throw new BusinessException(404, "升级包不存在");
        try {
            long packageSize = Files.size(packageFile);
            if (packageSize <= 0 || packageSize > properties.getMaxPackageBytes()) {
                throw new BusinessException(400, "升级包大小超出平台限制");
            }
            try (ZipFile zip = new ZipFile(packageFile.toFile(), StandardCharsets.UTF_8)) {
                validateZipEntries(zip);
                ZipEntry manifestEntry = requiredEntry(zip, "manifest.json");
                ZipEntry backendEntry = requiredEntry(zip, "backend/security-alert-platform.jar");
                ZipEntry webEntry = requiredEntry(zip, "web.tar.gz");
                byte[] manifestBytes = readLimited(zip.getInputStream(manifestEntry), MAX_MANIFEST_BYTES,
                        "manifest.json 过大");
                Map<String, Object> manifest = objectMapper.readValue(manifestBytes, new TypeReference<>() {});
                ManifestFields fields = validateManifest(manifest);

                String actualBackend = digestLimited(zip.getInputStream(backendEntry), properties.getMaxPackageBytes(),
                        "后端程序过大");
                String actualWeb = digestLimited(zip.getInputStream(webEntry), properties.getMaxPackageBytes(),
                        "前端程序过大");
                if (!fields.backendSha256().equalsIgnoreCase(actualBackend)
                        || !fields.webSha256().equalsIgnoreCase(actualWeb)) {
                    throw new BusinessException(400, "升级包文件哈希校验失败");
                }
                validateWebArchive(zip.getInputStream(webEntry));

                ZipEntry signatureEntry = zip.getEntry("manifest.sig");
                boolean signatureValid = false;
                if (signatureEntry != null) {
                    byte[] encoded = readLimited(zip.getInputStream(signatureEntry), MAX_SIGNATURE_BYTES, "升级包签名过大");
                    signatureValid = verifySignature(manifestBytes, encoded);
                }
                if (properties.isRequireSignature() && !signatureValid) {
                    throw new BusinessException(400, "升级包未通过平台 Ed25519 发布签名校验");
                }

                return new VerifiedPackage(fields.schemaVersion(), fields.packageId(), fields.version(),
                        fields.compatibleFrom(), fields.releaseNotes(), fields.targetOs(), fields.targetArch(),
                        fields.minFreeSpaceBytes(), fields.databaseMigration(), fields.changes(),
                        fields.backendSha256().toLowerCase(Locale.ROOT), fields.webSha256().toLowerCase(Locale.ROOT),
                        signatureValid, packageSize, sha256(packageFile), manifest);
            }
        } catch (BusinessException error) {
            throw error;
        } catch (Exception error) {
            throw new BusinessException(400, "升级包结构解析失败：" + safeMessage(error));
        }
    }

    private void validateZipEntries(ZipFile zip) {
        Enumeration<? extends ZipEntry> entries = zip.entries();
        Set<String> names = new HashSet<>();
        int count = 0;
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            String name = entry.getName();
            count++;
            if (count > MAX_ZIP_ENTRIES || name == null || name.isBlank() || name.contains("\\")
                    || name.startsWith("/") || name.contains("../") || !names.add(name)) {
                throw new BusinessException(400, "升级包包含非法或重复路径");
            }
            if (!ALLOWED_ENTRIES.contains(name) || (entry.isDirectory() && !"backend/".equals(name))) {
                throw new BusinessException(400, "升级包包含未声明文件：" + name);
            }
        }
        if (!names.contains("manifest.json") || !names.contains("backend/security-alert-platform.jar")
                || !names.contains("web.tar.gz")) {
            throw new BusinessException(400, "升级包缺少 manifest.json、后端程序或前端程序");
        }
    }

    private ZipEntry requiredEntry(ZipFile zip, String name) {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null || entry.isDirectory()) throw new BusinessException(400, "升级包缺少 " + name);
        return entry;
    }

    private ManifestFields validateManifest(Map<String, Object> manifest) {
        if (!(manifest.get("schemaVersion") instanceof Number schemaNumber)
                || schemaNumber.intValue() != schemaNumber.doubleValue()) {
            throw new BusinessException(400, "升级包清单版本必须为整数");
        }
        int schemaVersion = schemaNumber.intValue();
        String packageId = text(manifest.get("packageId"));
        String version = text(manifest.get("version"));
        String backendHash = text(manifest.get("backendSha256"));
        String webHash = text(manifest.get("webSha256"));
        if (schemaVersion != 1) throw new BusinessException(400, "不支持的升级包清单版本");
        if (!packageId.matches("[A-Za-z0-9][A-Za-z0-9._-]{2,127}")) {
            throw new BusinessException(400, "升级包 packageId 不合法");
        }
        if (!VERSION_PATTERN.matcher(version).matches()) {
            throw new BusinessException(400, "升级包目标版本格式不合法");
        }
        if (!backendHash.matches("[a-fA-F0-9]{64}") || !webHash.matches("[a-fA-F0-9]{64}")) {
            throw new BusinessException(400, "升级包清单哈希字段不完整");
        }
        List<String> compatible = stringList(manifest.get("compatibleFrom"));
        if (compatible.isEmpty() || compatible.size() > 100
                || compatible.stream().anyMatch(value -> !"*".equals(value)
                && !VERSION_PATTERN.matcher(value).matches())) {
            throw new BusinessException(400, "升级包 compatibleFrom 不合法");
        }
        if (!(manifest.get("releaseNotes") instanceof String releaseNotes)) {
            throw new BusinessException(400, "升级说明必须为字符串");
        }
        if (releaseNotes.length() > 8_000) throw new BusinessException(400, "升级说明过长");
        String targetOs = defaultText(manifest.get("targetOs"), "linux").toLowerCase(Locale.ROOT);
        String targetArch = defaultText(manifest.get("targetArch"), "any").toLowerCase(Locale.ROOT);
        if (!targetOs.matches("any|linux") || !targetArch.matches("any|amd64|x86_64|arm64|aarch64")) {
            throw new BusinessException(400, "升级包目标操作系统或架构不合法");
        }
        Object minimumValue = manifest.get("minFreeSpaceBytes");
        if (!(minimumValue instanceof Number minimumNumber)
                || minimumNumber.longValue() != minimumNumber.doubleValue()) {
            throw new BusinessException(400, "升级包最小磁盘空间要求必须为整数");
        }
        long minFreeSpace = minimumNumber.longValue();
        if (minFreeSpace < 0 || minFreeSpace > 10L * 1024 * 1024 * 1024 * 1024) {
            throw new BusinessException(400, "升级包最小磁盘空间要求不合法");
        }
        if (!(manifest.get("databaseMigration") instanceof Boolean databaseMigration)) {
            throw new BusinessException(400, "升级包 databaseMigration 必须为布尔值");
        }
        List<Map<String, String>> changes = validateChanges(manifest.get("changes"));
        return new ManifestFields(schemaVersion, packageId, version, compatible, releaseNotes, targetOs, targetArch,
                minFreeSpace, databaseMigration, changes, backendHash, webHash);
    }

    private List<Map<String, String>> validateChanges(Object value) {
        if (value == null) throw new BusinessException(400, "升级包必须声明变更清单");
        List<Map<String, Object>> raw;
        try {
            raw = objectMapper.convertValue(value, new TypeReference<>() {});
        } catch (Exception error) {
            throw new BusinessException(400, "升级包 changes 字段不合法");
        }
        if (raw.isEmpty() || raw.size() > 500) {
            throw new BusinessException(400, "升级包变更摘要必须包含 1 至 500 条");
        }
        List<Map<String, String>> result = new ArrayList<>();
        for (Map<String, Object> item : raw) {
            String action = text(item.get("action")).toUpperCase(Locale.ROOT);
            String path = text(item.get("path"));
            String summary = text(item.get("summary"));
            if (!item.keySet().equals(Set.of("action", "path", "summary"))
                    || !action.matches("ADD|MODIFY|DELETE") || !safeRelativePath(path)
                    || summary.isBlank() || summary.length() > 500) {
                throw new BusinessException(400, "升级包变更摘要包含非法内容");
            }
            Map<String, String> change = new LinkedHashMap<>();
            change.put("action", action);
            change.put("path", path);
            change.put("summary", summary);
            result.add(change);
        }
        return List.copyOf(result);
    }

    private void validateWebArchive(InputStream compressed) {
        try (InputStream source = compressed;
             GzipCompressorInputStream gzip = new GzipCompressorInputStream(source);
             TarArchiveInputStream tar = new TarArchiveInputStream(gzip)) {
            TarArchiveEntry entry;
            long total = 0;
            int count = 0;
            boolean indexFound = false;
            byte[] buffer = new byte[64 * 1024];
            while ((entry = tar.getNextTarEntry()) != null) {
                count++;
                String name = entry.getName();
                if ((".".equals(name) || "./".equals(name)) && entry.isDirectory()) continue;
                if (count > properties.getMaxWebEntries() || !safeRelativePath(name)
                        || entry.isSymbolicLink() || entry.isLink() || entry.isCharacterDevice()
                        || entry.isBlockDevice() || entry.isFIFO() || (!entry.isFile() && !entry.isDirectory())) {
                    throw new BusinessException(400, "前端归档包含不安全的文件类型或路径");
                }
                if (entry.isFile()) {
                    indexFound |= "index.html".equals(name) || "./index.html".equals(name);
                    int read;
                    while ((read = tar.read(buffer)) != -1) {
                        total += read;
                        if (total > properties.getMaxWebBytes()) {
                            throw new BusinessException(400, "前端归档解压后超过平台限制");
                        }
                    }
                }
            }
            if (!indexFound) throw new BusinessException(400, "前端归档根目录缺少 index.html");
        } catch (BusinessException error) {
            throw error;
        } catch (Exception error) {
            throw new BusinessException(400, "前端归档校验失败：" + safeMessage(error));
        }
    }

    private boolean verifySignature(byte[] manifestBytes, byte[] encodedSignature) {
        String configuredPath = properties.getPublicKeyPath();
        if (configuredPath == null || configuredPath.isBlank()) return false;
        try {
            Path keyPath = Path.of(configuredPath).toAbsolutePath().normalize();
            if (!Files.isRegularFile(keyPath)) return false;
            String pem = Files.readString(keyPath, StandardCharsets.US_ASCII)
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s", "");
            PublicKey publicKey = KeyFactory.getInstance("Ed25519")
                    .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(pem)));
            byte[] signatureBytes = Base64.getMimeDecoder().decode(new String(encodedSignature, StandardCharsets.US_ASCII));
            Signature signature = Signature.getInstance("Ed25519");
            signature.initVerify(publicKey);
            signature.update(manifestBytes);
            return signature.verify(signatureBytes);
        } catch (Exception ignored) {
            return false;
        }
    }

    private byte[] readLimited(InputStream stream, int limit, String message) throws Exception {
        try (InputStream input = stream; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16 * 1024];
            int total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > limit) throw new BusinessException(400, message);
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        }
    }

    private String digestLimited(InputStream stream, long limit, String message) throws Exception {
        try (InputStream input = stream) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            long total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > limit) throw new BusinessException(400, message);
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        }
    }

    private String sha256(Path file) throws Exception {
        try (InputStream input = Files.newInputStream(file)) {
            return digestLimited(input, properties.getMaxPackageBytes(), "升级包大小超出平台限制");
        }
    }

    private List<String> stringList(Object value) {
        try {
            List<String> values = objectMapper.convertValue(value, new TypeReference<>() {});
            return values == null ? List.of() : values.stream().map(String::trim).filter(item -> !item.isBlank()).toList();
        } catch (Exception error) {
            throw new BusinessException(400, "升级包版本兼容清单不合法");
        }
    }

    private boolean safeRelativePath(String value) {
        if (value == null || value.isBlank() || value.length() > 1024 || value.contains("\\")
                || value.startsWith("/") || value.indexOf('\0') >= 0) return false;
        try {
            Path base = Path.of("payload").toAbsolutePath().normalize();
            Path resolved = base.resolve(value).normalize();
            return resolved.startsWith(base) && !resolved.equals(base);
        } catch (Exception error) {
            return false;
        }
    }

    private String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private String defaultText(Object value, String fallback) {
        String result = text(value);
        return result.isBlank() ? fallback : result;
    }

    private String safeMessage(Exception error) {
        String message = error.getMessage();
        if (message == null || message.isBlank()) return error.getClass().getSimpleName();
        return message.length() > 200 ? message.substring(0, 200) : message;
    }

    private record ManifestFields(int schemaVersion, String packageId, String version, List<String> compatibleFrom,
                                  String releaseNotes, String targetOs, String targetArch, long minFreeSpaceBytes,
                                  boolean databaseMigration, List<Map<String, String>> changes,
                                  String backendSha256, String webSha256) {}

    public record VerifiedPackage(int schemaVersion, String packageId, String version, List<String> compatibleFrom,
                                  String releaseNotes, String targetOs, String targetArch, long minFreeSpaceBytes,
                                  boolean databaseMigration, List<Map<String, String>> changes,
                                  String backendSha256, String webSha256, boolean signatureValid,
                                  long packageSize, String packageSha256, Map<String, Object> manifest) {}
}
