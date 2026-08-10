package com.sec.alert.admin.upgrade;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sec.alert.admin.upgrade.UpgradePackageVerifier.VerifiedPackage;
import com.sec.alert.core.common.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class SoftwareUpgradeService {
    private static final Set<String> ACTIVE_STATUSES = Set.of("QUEUED", "RUNNING");
    private static final Set<String> TERMINAL_STATUSES = Set.of(
            "SUCCEEDED", "FAILED", "ROLLED_BACK", "ROLLBACK_FAILED", "CANCELLED");
    private static final Duration STALE_LOCK_AGE = Duration.ofHours(2);

    private final ObjectMapper objectMapper;
    private final UpgradePackageVerifier verifier;
    private final UpgradeProperties properties;
    private final JdbcTemplate jdbcTemplate;

    @Value("${platform.maintenance.data-dir:data/maintenance}")
    private String dataDir;

    public Map<String, Object> capabilities() {
        String current = currentVersion();
        Map<String, Object> heartbeat = runnerHeartbeat();
        boolean runnerReady = properties.isDispatcherEnabled()
                && Boolean.TRUE.equals(heartbeat.get("fresh"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", true);
        result.put("mode", "SIGNED_OFFLINE_RELEASE");
        result.put("onlineUpgradeEnabled", false);
        result.put("dispatcherEnabled", properties.isDispatcherEnabled());
        result.put("runnerReady", runnerReady);
        result.put("runnerHeartbeatAt", heartbeat.get("at"));
        result.put("runnerHeartbeatAgeSeconds", heartbeat.get("ageSeconds"));
        result.put("runnerHeartbeatMaxAgeSeconds", properties.getHeartbeatMaxAgeSeconds());
        result.put("databaseBackupEnabled", properties.isDatabaseBackupEnabled());
        result.put("signatureRequired", properties.isRequireSignature());
        result.put("publicKeyConfigured", publicKeyConfigured());
        result.put("currentVersion", current);
        result.put("packageSchemaVersion", 1);
        result.put("maxPackageBytes", properties.getMaxPackageBytes());
        result.put("allowDowngrade", false);
        result.put("activeJob", activeJob().orElse(null));
        result.put("supportedArtifacts", List.of("BACKEND_JAR", "WEB_RELEASE"));
        result.put("deploymentStrategy", "ATOMIC_RELEASE_SWITCH");
        return result;
    }

    public synchronized Map<String, Object> store(MultipartFile file, String operator, String sourceIp) {
        if (file == null || file.isEmpty()) throw new BusinessException(400, "请选择升级包");
        if (file.getSize() <= 0 || file.getSize() > properties.getMaxPackageBytes()) {
            throw new BusinessException(400, "升级包大小超出平台限制");
        }
        String originalName = safeDisplayName(file.getOriginalFilename());
        if (!originalName.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            throw new BusinessException(400, "平台离线升级包必须为 zip 格式");
        }
        Path packages = packagesDirectory();
        Path temporary = null;
        try {
            Files.createDirectories(packages);
            temporary = Files.createTempFile(packages, ".upload-", ".zip");
            copyLimited(file.getInputStream(), temporary, properties.getMaxPackageBytes());
            VerifiedPackage verified = verifier.verify(temporary);
            Path destination = packageFile(verified.packageId());
            Path metadataFile = packageMetadataFile(verified.packageId());
            if (Files.exists(destination) || Files.exists(metadataFile)) {
                if (Files.isRegularFile(destination)
                        && verified.packageSha256().equalsIgnoreCase(sha256(destination))) {
                    Files.deleteIfExists(temporary);
                    temporary = null;
                    if (Files.isRegularFile(metadataFile)) {
                        return readJson(metadataFile);
                    }
                    Map<String, Object> repaired = packageMetadata(
                            verified, originalName, operator, sourceIp);
                    writeJson(metadataFile, repaired);
                    appendAudit("PACKAGE_METADATA_REPAIRED", operator, Map.of(
                            "packageId", verified.packageId(), "version", verified.version(),
                            "packageSha256", verified.packageSha256(), "sourceIp", sourceIp));
                    log.warn("检测到升级包元数据缺失，已从重新验签的同一包恢复 packageId={}",
                            verified.packageId());
                    return repaired;
                }
                throw new BusinessException(409, "packageId 已存在，请为新的发布包生成唯一标识");
            }
            moveAtomic(temporary, destination);
            temporary = null;
            Map<String, Object> metadata = packageMetadata(verified, originalName, operator, sourceIp);
            try {
                writeJson(metadataFile, metadata);
            } catch (RuntimeException error) {
                try {
                    Files.deleteIfExists(destination);
                } catch (IOException cleanupError) {
                    error.addSuppressed(cleanupError);
                }
                throw error;
            }
            appendAudit("PACKAGE_VERIFIED", operator, Map.of(
                    "packageId", verified.packageId(), "version", verified.version(),
                    "packageSha256", verified.packageSha256(), "signatureValid", verified.signatureValid(),
                    "sourceIp", sourceIp));
            log.info("升级包验签完成 packageId={}, version={}, operator={}",
                    verified.packageId(), verified.version(), operator);
            return metadata;
        } catch (BusinessException error) {
            throw error;
        } catch (Exception error) {
            throw new BusinessException(500, "保存升级包失败：" + safeMessage(error));
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ignored) {
                }
            }
        }
    }

    public List<Map<String, Object>> packages() {
        Path directory = packagesDirectory();
        if (!Files.isDirectory(directory)) return List.of();
        Map<String, Map<String, Object>> latestJobs = latestJobsByPackage();
        try (var files = Files.list(directory)) {
            return files.filter(path -> path.getFileName().toString().endsWith(".json"))
                    .map(path -> {
                        try {
                            Map<String, Object> metadata = readJson(path);
                            String packageId = text(metadata.get("packageId"));
                            Map<String, Object> latest = latestJobs.get(packageId);
                            if (latest != null) {
                                metadata.put("lastJobId", latest.get("jobId"));
                                metadata.put("lastJob", latest);
                                metadata.put("status", latest.get("status"));
                            }
                            return metadata;
                        } catch (Exception error) {
                            log.warn("忽略损坏的升级包元数据 {}", path, error);
                            return Map.<String, Object>of();
                        }
                    })
                    .filter(value -> !value.isEmpty())
                    .sorted(Comparator.comparing(value -> text(value.get("uploadedAt")), Comparator.reverseOrder()))
                    .toList();
        } catch (IOException error) {
            throw new BusinessException(500, "读取升级包记录失败");
        }
    }

    public Map<String, Object> preflight(String packageId) {
        String id = checkedId(packageId, "升级包标识不合法");
        Map<String, Object> metadata = requirePackageMetadata(id);
        VerifiedPackage verified = verifier.verify(packageFile(id));
        String current = currentVersion();
        List<Map<String, Object>> checks = new ArrayList<>();

        boolean packageRecordBound = verified.packageSha256().equalsIgnoreCase(text(metadata.get("sha256")));
        check(checks, "PACKAGE_INTEGRITY", "升级包完整性", packageRecordBound, true,
                packageRecordBound ? "整包及前后端程序 SHA-256 校验通过"
                        : "升级包内容与上传验签记录不一致，必须删除后重新上传");
        boolean signatureOk = verified.signatureValid() || !properties.isRequireSignature();
        check(checks, "PUBLISHER_SIGNATURE", "发布者签名", signatureOk, true,
                verified.signatureValid() ? "Ed25519 发布签名有效"
                        : properties.isRequireSignature() ? "未通过可信发布公钥验签" : "开发模式未强制签名");
        boolean compatible = verified.compatibleFrom().stream()
                .anyMatch(value -> "*".equals(value) || value.equalsIgnoreCase(current));
        check(checks, "VERSION_COMPATIBILITY", "版本兼容性", compatible, true,
                compatible ? current + " 可升级到 " + verified.version()
                        : "当前版本 " + current + " 不在 compatibleFrom 中");
        boolean differentVersion = !normalizeVersion(current).equals(normalizeVersion(verified.version()));
        check(checks, "VERSION_CHANGE", "目标版本", differentVersion, true,
                differentVersion ? current + " → " + verified.version() : "目标版本与当前版本相同");
        boolean downgradeAllowed = compareVersions(verified.version(), current) >= 0;
        check(checks, "DOWNGRADE_POLICY", "降级策略", downgradeAllowed, true,
                downgradeAllowed ? "符合平台版本策略" : "平台禁止直接安装低于当前版本的发布包");

        String os = System.getProperty("os.name", "unknown").toLowerCase(Locale.ROOT);
        String arch = normalizeArch(System.getProperty("os.arch", "unknown"));
        boolean osCompatible = "any".equals(verified.targetOs()) || os.contains(verified.targetOs());
        boolean archCompatible = "any".equals(verified.targetArch())
                || normalizeArch(verified.targetArch()).equals(arch);
        check(checks, "TARGET_PLATFORM", "目标平台", osCompatible && archCompatible, true,
                "主机 " + os + "/" + arch + "，升级包 " + verified.targetOs() + "/" + verified.targetArch());

        long usable = usableSpace();
        long required = Math.max(properties.getMinimumFreeBytes(),
                Math.max(verified.minFreeSpaceBytes(), safeMultiply(verified.packageSize(), 3)));
        check(checks, "DISK_SPACE", "可用磁盘空间", usable >= required, true,
                "可用 " + usable + " 字节，需要至少 " + required + " 字节");
        Map<String, Object> heartbeat = runnerHeartbeat();
        boolean dispatcher = properties.isDispatcherEnabled();
        boolean heartbeatFresh = Boolean.TRUE.equals(heartbeat.get("fresh"));
        String agentDetail;
        if (!dispatcher) {
            agentDetail = "当前环境未启用独立升级执行器";
        } else if (!heartbeatFresh) {
            agentDetail = "root 升级执行器心跳缺失或已过期，提交将产生永久排队任务，已阻断";
        } else {
            agentDetail = "root 升级执行器心跳正常（" + heartbeat.get("ageSeconds") + " 秒前上报）";
        }
        check(checks, "UPGRADE_AGENT", "独立升级执行器", dispatcher && heartbeatFresh, true, agentDetail);
        boolean idle = activeJob().isEmpty();
        check(checks, "EXCLUSIVE_LOCK", "升级任务互斥", idle, true,
                idle ? "当前没有正在排队或执行的升级任务" : "已有升级任务正在执行");
        if (verified.databaseMigration()) {
            check(checks, "DATABASE_BACKUP", "数据库迁移保护", properties.isDatabaseBackupEnabled(), true,
                    properties.isDatabaseBackupEnabled()
                            ? "发布包声明包含数据库迁移，执行器将停服并创建可恢复的全库备份"
                            : "发布包包含数据库迁移，但尚未启用并验证全库备份/恢复能力");
        }

        boolean ready = checks.stream().noneMatch(item -> Boolean.TRUE.equals(item.get("blocking"))
                && "FAIL".equals(item.get("status")));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ready", ready);
        result.put("packageId", id);
        result.put("packageSha256", verified.packageSha256());
        result.put("fromVersion", current);
        result.put("targetVersion", verified.version());
        result.put("releaseNotes", verified.releaseNotes());
        result.put("changes", verified.changes());
        result.put("databaseMigration", verified.databaseMigration());
        result.put("signatureValid", verified.signatureValid());
        result.put("checks", checks);
        result.put("checkedAt", LocalDateTime.now().toString());
        result.put("package", metadata);
        return result;
    }

    public synchronized Map<String, Object> execute(String packageId, String operator, String sourceIp,
                                                     String reason, String changeTicket) {
        Map<String, Object> preflight = preflight(packageId);
        if (!Boolean.TRUE.equals(preflight.get("ready"))) {
            throw new BusinessException(409, "生产预检未通过，禁止提交升级任务");
        }
        ensureNoActiveJob();
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("schemaVersion", 1);
        request.put("type", "INSTALL");
        request.put("packageId", packageId);
        request.put("packageFile", packageFile(packageId).toAbsolutePath().normalize().toString());
        request.put("packageSha256", preflight.get("packageSha256"));
        request.put("fromVersion", preflight.get("fromVersion"));
        request.put("targetVersion", preflight.get("targetVersion"));
        request.put("submittedBy", operator);
        request.put("sourceIp", sourceIp);
        request.put("reason", requiredLimited(reason, 500, "变更原因"));
        request.put("changeTicket", requiredLimited(changeTicket, 120, "变更工单"));
        request.put("preflight", preflight.get("checks"));
        return createJob(request);
    }

    public List<Map<String, Object>> jobs() {
        reconcileCompletedAudits();
        reconcileActiveLock();
        Path directory = jobsDirectory();
        if (!Files.isDirectory(directory)) return List.of();
        try (var paths = Files.list(directory)) {
            return paths.filter(Files::isDirectory)
                    .map(this::readJobSafely)
                    .filter(value -> !value.isEmpty())
                    .peek(job -> job.put("rollbackAvailable", rollbackAvailable(job)))
                    .sorted(Comparator.comparing(value -> text(value.get("submittedAt")), Comparator.reverseOrder()))
                    .toList();
        } catch (IOException error) {
            throw new BusinessException(500, "读取升级任务失败");
        }
    }

    public Map<String, Object> job(String jobId) {
        Path directory = checkedJobDirectory(jobId);
        Map<String, Object> result = readJobSafely(directory);
        if (result.isEmpty()) throw new BusinessException(404, "升级任务不存在");
        result.put("rollbackAvailable", rollbackAvailable(result));
        return result;
    }

    public synchronized Map<String, Object> rollback(String sourceJobId, String operator, String sourceIp,
                                                      String reason, String changeTicket) {
        Map<String, Object> source = job(sourceJobId);
        if (!"INSTALL".equalsIgnoreCase(text(source.get("type")))) {
            throw new BusinessException(409, "只能对软件安装任务执行人工回滚");
        }
        String sourceStatus = text(source.get("status"));
        if (!Set.of("SUCCEEDED", "FAILED", "ROLLBACK_FAILED").contains(sourceStatus)) {
            throw new BusinessException(409, "该任务状态不允许人工回滚");
        }
        if ("SUCCEEDED".equals(sourceStatus)
                && !normalizeVersion(currentVersion()).equalsIgnoreCase(
                normalizeVersion(text(source.get("targetVersion"))))) {
            throw new BusinessException(409, "该任务已不是当前运行版本，禁止跨版本链回滚");
        }
        if (text(source.get("previousRelease")).isBlank()) {
            throw new BusinessException(409, "该升级任务没有可用的上一版本快照");
        }
        if (!rollbackAvailable(source)) {
            throw new BusinessException(409, "该任务已不是当前激活世代，禁止回滚");
        }
        if (!properties.isDispatcherEnabled()
                || !Boolean.TRUE.equals(runnerHeartbeat().get("fresh"))) {
            throw new BusinessException(409, "独立升级执行器未就绪（未启用或心跳过期），禁止提交回滚任务");
        }
        ensureNoActiveJob();
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("schemaVersion", 1);
        request.put("type", "ROLLBACK");
        request.put("targetJobId", sourceJobId);
        request.put("packageId", source.get("packageId"));
        request.put("fromVersion", currentVersion());
        request.put("targetVersion", source.get("fromVersion"));
        request.put("previousRelease", source.get("previousRelease"));
        request.put("submittedBy", operator);
        request.put("sourceIp", sourceIp);
        request.put("reason", requiredLimited(reason, 500, "回滚原因"));
        request.put("changeTicket", requiredLimited(changeTicket, 120, "变更工单"));
        return createJob(request);
    }

    public synchronized Map<String, Object> deletePackage(String packageId, String operator, String sourceIp) {
        String id = checkedId(packageId, "升级包标识不合法");
        requirePackageMetadata(id);
        boolean inUse = jobs().stream().anyMatch(job -> id.equals(text(job.get("packageId")))
                && ACTIVE_STATUSES.contains(text(job.get("status"))));
        if (inUse) throw new BusinessException(409, "升级包正在被任务使用，不能删除");
        try {
            // 先删元数据再删包体：中途崩溃只残留无元数据的 ZIP，
            // 重新上传同一 packageId 时会按内容哈希自动修复元数据，不会留下幽灵记录
            Files.deleteIfExists(packageMetadataFile(id));
            Files.deleteIfExists(packageFile(id));
            appendAudit("PACKAGE_DELETED", operator, Map.of("packageId", id, "sourceIp", sourceIp));
            return Map.of("deleted", true, "packageId", id);
        } catch (IOException error) {
            throw new BusinessException(500, "删除升级包失败");
        }
    }

    public String currentVersion() {
        List<Path> candidates = new ArrayList<>();
        configuredUpgradeFile(properties.getVersionFile(), "installed-version.json").ifPresent(candidates::add);
        candidates.add(upgradeRoot().resolve("installed-version.json"));
        for (Path candidate : candidates) {
            if (!Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) continue;
            try {
                String content = Files.readString(candidate, StandardCharsets.UTF_8).trim();
                if (content.startsWith("{")) {
                    Map<String, Object> value = objectMapper.readValue(content, new TypeReference<>() {});
                    String version = text(value.get("version"));
                    if (!version.isBlank()) return version;
                } else if (!content.isBlank()) {
                    return content;
                }
            } catch (Exception error) {
                log.warn("忽略无法读取的升级版本文件");
            }
        }
        return properties.getCurrentVersion();
    }

    private Map<String, Object> runnerHeartbeat() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("fresh", false);
        result.put("at", null);
        result.put("ageSeconds", null);
        Path file = heartbeatFile();
        if (file == null) {
            log.warn("拒绝不安全的升级执行器心跳文件配置");
            return result;
        }
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                log.warn("升级执行器心跳文件不可用");
                return result;
            }
            Map<String, Object> value = objectMapper.readValue(
                    Files.readString(file, StandardCharsets.UTF_8), new TypeReference<>() {});
            String at = text(value.get("at"));
            if (at.isBlank()) {
                log.warn("升级执行器心跳文件缺少有效 at 字段");
                return result;
            }
            long age = Duration.between(Instant.parse(at), Instant.now()).getSeconds();
            result.put("at", at);
            result.put("ageSeconds", age);
            result.put("fresh", age >= 0 && age <= properties.getHeartbeatMaxAgeSeconds());
        } catch (Exception error) {
            log.warn("升级执行器心跳不可读");
        }
        return result;
    }

    private Path heartbeatFile() {
        return configuredUpgradeFile(properties.getHeartbeatFile(), "runner-heartbeat.json").orElse(null);
    }

    private Map<String, String> installedReleaseInfo() {
        List<Path> candidates = new ArrayList<>();
        configuredUpgradeFile(properties.getVersionFile(), "installed-version.json").ifPresent(candidates::add);
        candidates.add(upgradeRoot().resolve("installed-version.json"));
        for (Path candidate : candidates) {
            if (!Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) continue;
            try {
                String content = Files.readString(candidate, StandardCharsets.UTF_8).trim();
                if (!content.startsWith("{")) continue;
                Map<String, Object> value = objectMapper.readValue(content, new TypeReference<>() {});
                Map<String, String> info = new LinkedHashMap<>();
                info.put("version", text(value.get("version")));
                info.put("release", text(value.get("release")));
                info.put("jobId", text(value.get("jobId")));
                return info;
            } catch (Exception error) {
                log.debug("忽略无法解析的安装版本文件 {}", candidate, error);
            }
        }
        return Map.of();
    }

    private boolean rollbackAvailable(Map<String, Object> job) {
        if (!"INSTALL".equalsIgnoreCase(text(job.get("type")))) return false;
        String status = text(job.get("status"));
        if (!Set.of("SUCCEEDED", "FAILED", "ROLLBACK_FAILED").contains(status)) return false;
        if (text(job.get("previousRelease")).isBlank()) return false;
        Map<String, String> installed = installedReleaseInfo();
        if (installed.isEmpty()) return false;
        String currentRelease = text(job.get("currentRelease"));
        if (currentRelease.isBlank()) return false;
        if ("SUCCEEDED".equals(status)) {
            // 只有产生当前激活世代的 INSTALL 任务可以回滚；同版本重复部署后旧任务立即失去资格
            return installed.get("jobId").equals(text(job.get("jobId")))
                    && installed.get("release").equals(currentRelease);
        }
        return installed.get("release").equals(currentRelease)
                && normalizeVersion(currentVersion()).equalsIgnoreCase(
                        normalizeVersion(text(job.get("targetVersion"))));
    }

    @Scheduled(fixedDelay = 30_000, initialDelay = 10_000)
    public synchronized void reconcileCompletedAudits() {
        for (Map<String, Object> job : jobsWithoutReconcile()) {
            String status = text(job.get("status"));
            if (!TERMINAL_STATUSES.contains(status)) continue;
            String jobId = text(job.get("jobId"));
            if (!jobId.matches("[0-9a-fA-F-]{36}")) continue;
            Path marker = jobsDirectory().resolve(jobId).resolve(".final-audited");
            if (Files.exists(marker)) continue;
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("jobId", jobId);
            details.put("packageId", job.getOrDefault("packageId", ""));
            details.put("fromVersion", job.getOrDefault("fromVersion", ""));
            details.put("targetVersion", job.getOrDefault("targetVersion", ""));
            details.put("status", status);
            details.put("phase", job.getOrDefault("phase", ""));
            details.put("message", job.getOrDefault("message", ""));
            details.put("sourceIp", job.getOrDefault("sourceIp", ""));
            String type = text(job.get("type"));
            String action = "ROLLBACK".equals(type) ? "ROLLBACK_" + status : "UPGRADE_" + status;
            appendAudit(action, text(job.get("submittedBy")), details);
            try {
                Files.createFile(marker);
            } catch (java.nio.file.FileAlreadyExistsException ignored) {
            } catch (IOException error) {
                log.warn("无法标记升级任务终态审计 jobId={}", jobId, error);
            }
        }
    }

    private Map<String, Object> createJob(Map<String, Object> request) {
        String jobId = UUID.randomUUID().toString();
        LocalDateTime submittedAt = LocalDateTime.now();
        request.put("jobId", jobId);
        request.put("submittedAt", submittedAt.toString());
        Path jobDirectory = jobsDirectory().resolve(jobId);
        // 暂存目录位于队列目录之外，root 执行器永远看不到未提交完成的任务
        Path staging = upgradeRoot().resolve(".staging-" + jobId);
        Path lock = activeLockFile();
        boolean lockCreated = false;
        try {
            Files.createDirectories(jobsDirectory());
            Files.createDirectory(staging);
            writeJson(staging.resolve("request.json"), request);

            Map<String, Object> status = new LinkedHashMap<>();
            status.put("jobId", jobId);
            status.put("status", "QUEUED");
            status.put("phase", "QUEUED");
            status.put("progress", 0);
            status.put("message", "等待独立升级执行器接管任务");
            status.put("logs", List.of(Map.of("at", submittedAt.toString(), "level", "INFO",
                    "message", "升级任务已进入安全执行队列")));
            status.put("updatedAt", submittedAt.toString());
            writeJson(staging.resolve("status.json"), status);
            Files.createFile(staging.resolve(".ready"));

            // 先抢占全局互斥锁，再原子发布任务目录；崩溃只留下可立即回收的孤儿锁或暂存目录
            Files.createFile(lock);
            lockCreated = true;
            Files.writeString(lock, jobId, StandardCharsets.US_ASCII,
                    StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
            forceFile(lock);
            forceDirectory(lock.getParent());
            moveAtomic(staging, jobDirectory);
            staging = null;

            appendAudit("ROLLBACK".equals(request.get("type")) ? "ROLLBACK_QUEUED" : "UPGRADE_QUEUED",
                    text(request.get("submittedBy")), Map.of(
                            "jobId", jobId,
                            "packageId", String.valueOf(request.getOrDefault("packageId", "")),
                            "fromVersion", String.valueOf(request.getOrDefault("fromVersion", "")),
                            "targetVersion", String.valueOf(request.getOrDefault("targetVersion", "")),
                            "changeTicket", String.valueOf(request.getOrDefault("changeTicket", "")),
                            "sourceIp", String.valueOf(request.getOrDefault("sourceIp", ""))));
            log.warn("已提交高危升级任务 jobId={}, type={}, operator={}, from={}, target={}", jobId,
                    request.get("type"), request.get("submittedBy"), request.get("fromVersion"), request.get("targetVersion"));
            return merge(new LinkedHashMap<>(request), status);
        } catch (java.nio.file.FileAlreadyExistsException error) {
            cleanupInterruptedCreate(staging, lock, lockCreated, jobId);
            throw new BusinessException(409, "已有升级任务正在排队或执行");
        } catch (BusinessException error) {
            cleanupInterruptedCreate(staging, lock, lockCreated, jobId);
            throw error;
        } catch (Exception error) {
            cleanupInterruptedCreate(staging, lock, lockCreated, jobId);
            throw new BusinessException(500, "创建升级任务失败：" + safeMessage(error));
        }
    }

    private Map<String, Object> readJobSafely(Path directory) {
        try {
            Map<String, Object> request = readJson(directory.resolve("request.json"));
            Map<String, Object> status = readJson(directory.resolve("status.json"));
            return merge(request, status);
        } catch (Exception error) {
            log.warn("忽略损坏的升级任务目录 {}", directory, error);
            return Map.of();
        }
    }

    private Map<String, Map<String, Object>> latestJobsByPackage() {
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        for (Map<String, Object> job : jobs()) {
            String packageId = text(job.get("packageId"));
            if (!packageId.isBlank()) result.putIfAbsent(packageId, job);
        }
        return result;
    }

    private java.util.Optional<Map<String, Object>> activeJob() {
        return jobsWithoutReconcile().stream()
                .filter(job -> ACTIVE_STATUSES.contains(text(job.get("status"))))
                .findFirst();
    }

    private List<Map<String, Object>> jobsWithoutReconcile() {
        Path directory = jobsDirectory();
        if (!Files.isDirectory(directory)) return List.of();
        try (var paths = Files.list(directory)) {
            return paths.filter(Files::isDirectory).map(this::readJobSafely)
                    .filter(value -> !value.isEmpty()).toList();
        } catch (IOException ignored) {
            return List.of();
        }
    }

    private void ensureNoActiveJob() {
        reconcileActiveLock();
        if (activeJob().isPresent() || Files.exists(activeLockFile())) {
            throw new BusinessException(409, "已有升级任务正在排队或执行");
        }
    }

    private void reconcileActiveLock() {
        sweepAbandonedStaging();
        Path lock = activeLockFile();
        if (!Files.isRegularFile(lock)) return;
        try {
            String jobId = Files.readString(lock, StandardCharsets.US_ASCII).trim();
            Path jobDirectory = jobsDirectory().resolve(jobId);
            // 锁指向的任务目录从未发布（createJob 在加锁后、原子发布前崩溃）：立即回收，不再阻断 2 小时
            if (jobId.isBlank() || !Files.isDirectory(jobDirectory)) {
                Files.deleteIfExists(lock);
                forceDirectory(lock.getParent());
                log.warn("回收指向不存在任务的升级互斥锁 jobId={}", jobId);
                return;
            }
            Map<String, Object> status = readJobSafely(jobDirectory);
            String state = text(status.get("status"));
            if (ACTIVE_STATUSES.contains(state)
                    && Files.isRegularFile(jobDirectory.resolve("request.json"))
                    && Files.isRegularFile(jobDirectory.resolve("status.json"))
                    && !Files.exists(jobDirectory.resolve(".ready"))
                    && !Files.exists(jobDirectory.resolve(".processing"))) {
                try {
                    Files.createFile(jobDirectory.resolve(".ready"));
                    forceDirectory(jobDirectory);
                    appendAudit("UPGRADE_REQUEUED", text(status.get("submittedBy")), Map.of(
                            "jobId", jobId,
                            "packageId", text(status.get("packageId")),
                            "sourceIp", text(status.get("sourceIp"))));
                    log.warn("检测到提交中断的升级任务，已重新投递 jobId={}", jobId);
                } catch (java.nio.file.FileAlreadyExistsException ignored) {
                }
            }
            boolean terminal = TERMINAL_STATUSES.contains(state);
            boolean stale = Files.getLastModifiedTime(lock).toInstant().isBefore(Instant.now().minus(STALE_LOCK_AGE));
            if (terminal || (status.isEmpty() && stale)) Files.deleteIfExists(lock);
        } catch (Exception error) {
            log.warn("升级互斥锁状态检查失败", error);
        }
    }

    private void sweepAbandonedStaging() {
        Path root = upgradeRoot();
        if (!Files.isDirectory(root)) return;
        try (var paths = Files.list(root)) {
            paths.filter(path -> path.getFileName().toString().startsWith(".staging-"))
                    .filter(Files::isDirectory)
                    .filter(path -> {
                        try {
                            return Files.getLastModifiedTime(path).toInstant()
                                    .isBefore(Instant.now().minus(Duration.ofMinutes(10)));
                        } catch (IOException error) {
                            return false;
                        }
                    })
                    .forEach(path -> {
                        try (var files = Files.list(path)) {
                            files.forEach(entry -> {
                                try {
                                    Files.deleteIfExists(entry);
                                } catch (IOException ignored) {
                                }
                            });
                            Files.deleteIfExists(path);
                            log.warn("清理提交中断遗留的升级任务暂存目录 {}", path.getFileName());
                        } catch (IOException error) {
                            log.warn("无法清理升级任务暂存目录 {}", path, error);
                        }
                    });
        } catch (IOException error) {
            log.warn("升级任务暂存目录清扫失败", error);
        }
    }

    private Map<String, Object> packageMetadata(VerifiedPackage verified, String displayName,
                                                String operator, String sourceIp) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("id", verified.packageId());
        metadata.put("name", verified.packageId());
        metadata.put("packageId", verified.packageId());
        metadata.put("displayName", displayName);
        metadata.put("schemaVersion", verified.schemaVersion());
        metadata.put("version", verified.version());
        metadata.put("compatibleFrom", verified.compatibleFrom());
        metadata.put("releaseNotes", verified.releaseNotes());
        metadata.put("targetOs", verified.targetOs());
        metadata.put("targetArch", verified.targetArch());
        metadata.put("databaseMigration", verified.databaseMigration());
        metadata.put("changes", verified.changes());
        metadata.put("backendSha256", verified.backendSha256());
        metadata.put("webSha256", verified.webSha256());
        metadata.put("signatureValid", verified.signatureValid());
        metadata.put("signatureStatus", verified.signatureValid() ? "VALID" : "NOT_REQUIRED");
        metadata.put("size", verified.packageSize());
        metadata.put("sha256", verified.packageSha256());
        metadata.put("status", "VERIFIED");
        metadata.put("uploadedBy", operator);
        metadata.put("sourceIp", sourceIp);
        metadata.put("uploadedAt", LocalDateTime.now().toString());
        metadata.put("createdAt", metadata.get("uploadedAt"));
        return metadata;
    }

    private Map<String, Object> requirePackageMetadata(String packageId) {
        String id = checkedId(packageId, "升级包标识不合法");
        Path metadata = packageMetadataFile(id);
        Path packagePath = packageFile(id);
        if (!Files.isRegularFile(metadata) || !Files.isRegularFile(packagePath)) {
            throw new BusinessException(404, "升级包不存在");
        }
        return readJson(metadata);
    }

    private void check(List<Map<String, Object>> checks, String code, String label,
                       boolean passed, boolean blocking, String detail) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("code", code);
        item.put("label", label);
        item.put("status", passed ? "PASS" : blocking ? "FAIL" : "WARN");
        item.put("blocking", blocking);
        item.put("detail", detail);
        checks.add(item);
    }

    private long usableSpace() {
        try {
            Files.createDirectories(upgradeRoot());
            FileStore store = Files.getFileStore(upgradeRoot());
            return store.getUsableSpace();
        } catch (IOException error) {
            return 0;
        }
    }

    private boolean publicKeyConfigured() {
        String path = properties.getPublicKeyPath();
        return path != null && !path.isBlank() && Files.isRegularFile(Path.of(path).toAbsolutePath().normalize());
    }

    private Path root() {
        if (dataDir == null || dataDir.isBlank()) throw new BusinessException(500, "升级数据目录配置无效");
        try {
            return Path.of(dataDir).toAbsolutePath().normalize();
        } catch (InvalidPathException error) {
            throw new BusinessException(500, "升级数据目录配置无效");
        }
    }

    private Path upgradeRoot() {
        return upgradePath("upgrade");
    }

    private Path packagesDirectory() {
        return upgradePath("upgrade", "packages");
    }

    private Path jobsDirectory() {
        return upgradePath("upgrade", "jobs");
    }

    private java.util.Optional<Path> configuredUpgradeFile(String configured, String defaultName) {
        Path base = upgradeRoot();
        if (configured == null || configured.isBlank()) return java.util.Optional.of(base.resolve(defaultName));
        try {
            Path value = Path.of(configured);
            Path resolved = (value.isAbsolute() ? value : base.resolve(value)).toAbsolutePath().normalize();
            return resolved.startsWith(base) && resolvesInsideUpgradeRoot(base, resolved)
                    ? java.util.Optional.of(resolved) : java.util.Optional.empty();
        } catch (IOException | InvalidPathException error) {
            return java.util.Optional.empty();
        }
    }

    private boolean resolvesInsideUpgradeRoot(Path base, Path candidate) throws IOException {
        Path realBase = base.toRealPath();
        Path existing = candidate;
        while (!Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            existing = existing.getParent();
            if (existing == null) return false;
        }
        return existing.toRealPath().startsWith(realBase);
    }

    private Path upgradePath(String... names) {
        Path value = root();
        for (String name : names) value = value.resolve(name);
        value = value.normalize();
        if (!value.startsWith(root())) throw new BusinessException(500, "升级路径配置无效");
        return value;
    }

    private Path packageFile(String packageId) {
        return packagesDirectory().resolve(checkedId(packageId, "升级包标识不合法") + ".zip");
    }

    private Path packageMetadataFile(String packageId) {
        return packagesDirectory().resolve(checkedId(packageId, "升级包标识不合法") + ".json");
    }

    private Path activeLockFile() {
        return upgradeRoot().resolve("active-job.lock");
    }

    private Path checkedJobDirectory(String jobId) {
        if (jobId == null || !jobId.matches("[0-9a-fA-F-]{36}")) {
            throw new BusinessException(400, "升级任务标识不合法");
        }
        Path base = jobsDirectory().normalize();
        Path value = base.resolve(jobId).normalize();
        if (!value.startsWith(base) || !Files.isDirectory(value)) throw new BusinessException(404, "升级任务不存在");
        return value;
    }

    private String checkedId(String value, String message) {
        if (value == null || !value.matches("[A-Za-z0-9][A-Za-z0-9._-]{2,127}")) {
            throw new BusinessException(400, message);
        }
        return value;
    }

    private void copyLimited(InputStream input, Path destination, long limit) throws IOException {
        try (InputStream source = input; var output = Files.newOutputStream(destination)) {
            byte[] buffer = new byte[64 * 1024];
            long total = 0;
            int read;
            while ((read = source.read(buffer)) != -1) {
                total += read;
                if (total > limit) throw new BusinessException(400, "升级包大小超出平台限制");
                output.write(buffer, 0, read);
            }
        }
        forceFile(destination);
    }

    private Map<String, Object> readJson(Path file) {
        try {
            return objectMapper.readValue(file.toFile(), new TypeReference<>() {});
        } catch (IOException error) {
            throw new BusinessException(500, "升级状态文件损坏：" + file.getFileName());
        }
    }

    private void writeJson(Path file, Object value) {
        try {
            Files.createDirectories(file.getParent());
            Path temporary = Files.createTempFile(file.getParent(), ".write-", ".tmp");
            try {
                objectMapper.writerWithDefaultPrettyPrinter().writeValue(temporary.toFile(), value);
                forceFile(temporary);
                moveAtomic(temporary, file);
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException error) {
            throw new BusinessException(500, "保存升级状态失败");
        }
    }

    private void appendAudit(String action, String operator, Map<String, Object> details) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("at", LocalDateTime.now().toString());
        event.put("action", action);
        event.put("operator", operator);
        event.put("details", details);
        try {
            Path file = upgradeRoot().resolve("audit.jsonl");
            Files.createDirectories(file.getParent());
            String line = objectMapper.writeValueAsString(event) + System.lineSeparator();
            Files.writeString(file, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
        } catch (Exception error) {
            log.error("写入升级审计日志失败 action={}, operator={}", action, operator, error);
        }
        try {
            String sourceIp = text(details.get("sourceIp"));
            String targetId = text(details.get("jobId"));
            if (targetId.isBlank()) targetId = text(details.get("packageId"));
            String result = action.contains("FAILED") ? "FAILED"
                    : action.contains("ROLLED_BACK") ? "ROLLED_BACK"
                    : action.endsWith("_QUEUED") ? "QUEUED" : "SUCCESS";
            jdbcTemplate.update("""
                    INSERT INTO sec_operation_audit
                    (id, module, action, operator, source_ip, target_id, result, details, create_time)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID().toString(), "SOFTWARE_UPGRADE", action, operator,
                    sourceIp, targetId, result, objectMapper.writeValueAsString(details), LocalDateTime.now());
        } catch (Exception error) {
            log.error("写入数据库升级审计失败 action={}, operator={}", action, operator, error);
        }
    }

    private void moveAtomic(Path source, Path destination) throws IOException {
        try {
            Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException error) {
            Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING);
        }
        forceDirectory(destination.getParent());
    }

    private void forceFile(Path path) throws IOException {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
    }

    private void forceDirectory(Path directory) throws IOException {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) return;
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        }
    }

    private void cleanupInterruptedCreate(Path staging, Path lock, boolean lockCreated, String jobId) {
        try {
            if (staging != null && Files.isDirectory(staging)) {
                try (var files = Files.list(staging)) {
                    files.forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (IOException ignored) {
                        }
                    });
                }
                Files.deleteIfExists(staging);
            }
            if (lockCreated && Files.isRegularFile(lock)
                    && jobId.equals(Files.readString(lock, StandardCharsets.US_ASCII).trim())) {
                Files.deleteIfExists(lock);
            }
        } catch (Exception ignored) {
        }
    }

    private Map<String, Object> merge(Map<String, Object> left, Map<String, Object> right) {
        Map<String, Object> result = new LinkedHashMap<>(left);
        result.putAll(right);
        return result;
    }

    private String safeDisplayName(String value) {
        String name = value == null ? "upgrade.zip" : value.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).trim();
        if (name.isBlank()) name = "upgrade.zip";
        name = name.replaceAll("[^A-Za-z0-9._\\-\\u4e00-\\u9fa5]", "_");
        return name.length() > 180 ? name.substring(name.length() - 180) : name;
    }

    private String requiredLimited(String value, int max, String label) {
        String result = value == null ? "" : value.trim();
        if (result.isBlank()) throw new BusinessException(400, label + "不能为空");
        if (result.length() > max) throw new BusinessException(400, label + "过长");
        return result;
    }

    private long safeMultiply(long value, long multiplier) {
        if (value > Long.MAX_VALUE / multiplier) return Long.MAX_VALUE;
        return value * multiplier;
    }

    private int compareVersions(String left, String right) {
        int[] a = versionParts(left);
        int[] b = versionParts(right);
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int av = i < a.length ? a[i] : 0;
            int bv = i < b.length ? b[i] : 0;
            if (av != bv) return Integer.compare(av, bv);
        }
        return 0;
    }

    private int[] versionParts(String version) {
        String core = normalizeVersion(version).split("[-+]", 2)[0];
        String[] parts = core.split("\\.");
        int[] result = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                result[i] = Integer.parseInt(parts[i]);
            } catch (NumberFormatException ignored) {
                result[i] = 0;
            }
        }
        return result;
    }

    private String normalizeVersion(String version) {
        String result = text(version);
        return result.startsWith("V") || result.startsWith("v") ? result.substring(1) : result;
    }

    private String normalizeArch(String arch) {
        String result = text(arch).toLowerCase(Locale.ROOT);
        return switch (result) {
            case "x86_64", "x64" -> "amd64";
            case "aarch64" -> "arm64";
            default -> result;
        };
    }

    private String sha256(Path path) {
        try (InputStream input = Files.newInputStream(path)) {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) digest.update(buffer, 0, read);
            return java.util.HexFormat.of().formatHex(digest.digest());
        } catch (Exception error) {
            return "";
        }
    }

    private String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private String safeMessage(Exception error) {
        String message = error.getMessage();
        if (message == null || message.isBlank()) return error.getClass().getSimpleName();
        return message.length() > 240 ? message.substring(0, 240) : message;
    }
}
