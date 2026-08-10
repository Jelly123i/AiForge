package com.sec.alert.admin.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sec.alert.alert.entity.StandardAlertDTO;
import com.sec.alert.alert.repository.AlertRepository;
import com.sec.alert.core.common.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Service
@RequiredArgsConstructor
public class SystemMaintenanceService {
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final long DIAGNOSTIC_TIMEOUT_SECONDS = 12;
    private static final int DIAGNOSTIC_OUTPUT_LIMIT = 64 * 1024;
    private static final String PING_EXECUTABLE = "/usr/bin/ping";
    private static final String TRACEPATH_EXECUTABLE = "/usr/bin/tracepath";
    private static final String TRACEROUTE_EXECUTABLE = "/usr/bin/traceroute";

    private final ObjectMapper objectMapper;
    private final AlertRepository alertRepository;
    private final JdbcTemplate jdbcTemplate;
    private final AtomicReference<CaptureTask> activeCapture = new AtomicReference<>();
    private final AtomicReference<LocalDate> lastScheduledBackup = new AtomicReference<>();

    @Value("${platform.maintenance.data-dir:data/maintenance}")
    private String dataDir;

    public Map<String, Object> settings() {
        Path file = root().resolve("settings.json");
        Map<String, Object> defaults = defaultSettings();
        if (!Files.exists(file)) return defaults;
        try {
            defaults.putAll(objectMapper.readValue(file.toFile(), new TypeReference<>() {}));
            return defaults;
        } catch (IOException error) {
            throw new BusinessException(500, "读取维护配置失败");
        }
    }

    public Map<String, Object> saveSettings(Map<String, Object> input) {
        Map<String, Object> settings = defaultSettings();
        settings.putAll(input);
        writeJson(root().resolve("settings.json"), settings);
        return settings;
    }

    public Map<String, Object> cleanupAnalysis() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("alertCount", alertRepository.findAll(null, null).size());
        result.put("apiCallLogCount", count("sec_api_call_log"));
        result.put("apiCount", count("sec_api_interface"));
        result.put("backupBytes", directorySize(root().resolve("data-backups")));
        result.put("upgradeBytes", directorySize(root().resolve("upgrades")));
        result.put("logBytes", directorySize(Path.of("logs")));
        return result;
    }

    public Map<String, Object> syncTime() {
        Map<String, Object> configured = settings();
        String server = String.valueOf(configured.getOrDefault("ntpServer", "ntp.aliyun.com"));
        if (!server.matches("[A-Za-z0-9.-]{1,253}")) throw new BusinessException(400, "NTP 服务器地址不合法");
        List<String> output = new ArrayList<>();
        if (Files.isExecutable(Path.of("/usr/bin/timedatectl"))) {
            output.add(runCommand(List.of("/usr/bin/timedatectl", "set-ntp", "true"), 15));
        }
        Path chronyc = Files.isExecutable(Path.of("/usr/bin/chronyc")) ? Path.of("/usr/bin/chronyc") : Path.of("/usr/sbin/chronyc");
        if (Files.isExecutable(chronyc)) {
            output.add(runCommand(List.of(chronyc.toString(), "-a", "add", "server", server, "iburst"), 15));
            output.add(runCommand(List.of(chronyc.toString(), "-a", "makestep"), 20));
        }
        return Map.of("success", true, "server", server, "output", String.join("\n", output),
                "syncedAt", LocalDateTime.now().toString());
    }

    @Scheduled(cron = "0 0 */6 * * *")
    public void scheduledTimeSync() {
        if (!Boolean.parseBoolean(String.valueOf(settings().get("autoTimeSync")))) return;
        try {
            syncTime();
        } catch (Exception ignored) {
        }
    }

    public Map<String, Object> cleanupBusinessData() {
        Map<String, Object> backup = createDataBackup();
        int retentionDays = number(settings().get("logRetentionDays"), 180);
        LocalDateTime cutoff = LocalDateTime.now().minusDays(retentionDays);
        long alerts = alertRepository.deleteBefore(cutoff);
        int callLogs;
        try {
            callLogs = jdbcTemplate.update("DELETE FROM sec_api_call_log WHERE call_time < ?", cutoff);
        } catch (Exception ignored) {
            callLogs = 0;
        }
        long files = deleteOldFiles(Path.of("logs"), retentionDays) + deleteOldFiles(root().resolve("downloads"), retentionDays);
        return Map.of("backup", backup, "cutoff", cutoff.toString(), "deletedAlerts", alerts,
                "deletedCallLogs", callLogs, "deletedFiles", files);
    }

    @Scheduled(cron = "0 30 2 * * *")
    public void scheduledCleanup() {
        Map<String, Object> configured = settings();
        int threshold = number(configured.get("onlineDataThreshold"), 70);
        File rootFile = new File("/");
        double used = percent(rootFile.getTotalSpace() - rootFile.getUsableSpace(), rootFile.getTotalSpace());
        if (used >= threshold) cleanupBusinessData();
    }

    @Scheduled(cron = "0 * * * * *")
    public void scheduledDataBackup() {
        Map<String, Object> configured = settings();
        if (!Boolean.parseBoolean(String.valueOf(configured.get("backupEnabled")))) return;
        LocalTime target;
        try {
            target = LocalTime.parse(String.valueOf(configured.getOrDefault("backupTime", "02:00")));
        } catch (Exception ignored) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        if (now.getHour() != target.getHour() || now.getMinute() != target.getMinute()) return;
        if (now.toLocalDate().equals(lastScheduledBackup.get())) return;
        createDataBackup();
        lastScheduledBackup.set(now.toLocalDate());
    }

    public Map<String, Object> diagnose(String type, String target, Integer port) {
        if (target == null || !target.matches("[A-Za-z0-9.-]{1,253}")) {
            throw new BusinessException(400, "请输入合法的 IP 地址或域名");
        }
        long started = System.currentTimeMillis();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("type", type);
        result.put("target", target);
        try {
            InetAddress address = InetAddress.getByName(target);
            result.put("resolvedAddress", address.getHostAddress());
            if ("port".equalsIgnoreCase(type)) {
                if (port == null || port < 1 || port > 65535) throw new BusinessException(400, "请输入合法端口");
                try (Socket socket = new Socket()) {
                    socket.connect(new InetSocketAddress(address, port), 3000);
                    result.put("success", true);
                    result.put("output", "目标端口 " + port + " 可以连接");
                }
            } else if ("traceroute".equalsIgnoreCase(type)) {
                result.putAll(traceRoute(address.getHostAddress()));
            } else {
                result.putAll(execPing(address.getHostAddress()));
            }
        } catch (BusinessException error) {
            throw error;
        } catch (Exception error) {
            result.put("success", false);
            result.put("output", error.getMessage());
        }
        result.put("costTime", System.currentTimeMillis() - started);
        return result;
    }

    public Map<String, Object> createDataBackup() {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("type", "DATA");
        content.put("createdAt", LocalDateTime.now().toString());
        content.put("alerts", alertRepository.findAll(null, null));
        content.put("apiCallLogs", querySafely("SELECT * FROM sec_api_call_log WHERE deleted = 0"));
        return createBackup("data-backups", "data-backup", content);
    }

    public Map<String, Object> createConfigBackup(Map<String, Object> config) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("type", "CONFIG");
        content.put("createdAt", LocalDateTime.now().toString());
        content.put("config", config);
        content.put("systemPolicy", querySafely("SELECT * FROM sec_system_policy"));
        return createBackup("config-backups", "config-backup", content);
    }

    public Map<String, Object> restoreDataBackup(String name) {
        Path file = checkedBackup("data-backups", name);
        createDataBackup();
        try {
            Map<String, Object> content = objectMapper.readValue(file.toFile(), new TypeReference<>() {});
            List<StandardAlertDTO> alerts = objectMapper.convertValue(content.getOrDefault("alerts", List.of()),
                    new TypeReference<List<StandardAlertDTO>>() {});
            alertRepository.replaceAll(alerts);
            restoreCallLogs(objectMapper.convertValue(content.getOrDefault("apiCallLogs", List.of()),
                    new TypeReference<List<Map<String, Object>>>() {}));
            return Map.of("restoredAlerts", alerts.size(), "source", file.getFileName().toString());
        } catch (IOException error) {
            throw new BusinessException(400, "数据备份文件解析失败");
        }
    }

    public Map<String, Object> restoreConfigBackup(String name) {
        Path file = checkedBackup("config-backups", name);
        try {
            Map<String, Object> content = objectMapper.readValue(file.toFile(), new TypeReference<>() {});
            List<Map<String, Object>> policies = objectMapper.convertValue(content.getOrDefault("systemPolicy", List.of()),
                    new TypeReference<List<Map<String, Object>>>() {});
            if (!policies.isEmpty()) restorePolicy(policies.getFirst());
            Map<String, Object> config = objectMapper.convertValue(content.getOrDefault("config", Map.of()),
                    new TypeReference<Map<String, Object>>() {});
            Object maintenance = config.get("maintenance");
            if (maintenance instanceof Map<?, ?> map) {
                saveSettings(objectMapper.convertValue(map, new TypeReference<Map<String, Object>>() {}));
            }
            return Map.of("source", file.getFileName().toString(), "config", config);
        } catch (IOException error) {
            throw new BusinessException(400, "配置备份文件解析失败");
        }
    }

    public Map<String, Object> factoryReset() {
        Map<String, Object> dataBackup = createDataBackup();
        Map<String, Object> configBackup = createConfigBackup(Map.of("maintenance", settings()));
        alertRepository.replaceAll(List.of());
        jdbcTemplate.update("DELETE FROM sec_api_call_log");
        jdbcTemplate.update("DELETE FROM sec_api_interface");
        jdbcTemplate.update("UPDATE sec_system_policy SET password_length=12, login_attempts=5, session_timeout=30, strong_password=true, audit_enabled=true");
        try {
            Files.deleteIfExists(root().resolve("settings.json"));
        } catch (IOException ignored) {
        }
        return Map.of("dataBackup", dataBackup, "configBackup", configBackup, "preserved", List.of("管理员账号", "网络配置", "授权信息"));
    }

    public Map<String, Object> schedulePowerAction(String action) {
        if (!List.of("reboot", "poweroff").contains(action)) throw new BusinessException(400, "不支持的设备操作");
        String unit = "aegis-" + action + "-" + System.currentTimeMillis();
        runCommand(List.of("/usr/bin/systemd-run", "--unit=" + unit, "--on-active=5s", "/usr/bin/systemctl", action), 15);
        return Map.of("scheduled", true, "action", action, "delaySeconds", 5);
    }

    public Map<String, Object> configureSsh(boolean enabled, String publicKey, List<String> whitelist) {
        Path dropIn = Path.of("/etc/ssh/sshd_config.d/99-aegis-platform.conf");
        if (enabled) {
            if (publicKey == null || !(publicKey.startsWith("ssh-ed25519 ") || publicKey.startsWith("ssh-rsa "))) {
                throw new BusinessException(400, "启用 SSH 前必须提供合法的 SSH 公钥");
            }
            if (whitelist == null || whitelist.isEmpty() || whitelist.stream().anyMatch(ip -> !validIpOrCidr(ip))) {
                throw new BusinessException(400, "启用 SSH 前必须配置合法的 IP 白名单");
            }
            try {
                Path sshDirectory = Path.of("/root/.ssh");
                Files.createDirectories(sshDirectory);
                Path authorizedKeys = sshDirectory.resolve("authorized_keys");
                List<String> existing = Files.exists(authorizedKeys) ? Files.readAllLines(authorizedKeys) : new ArrayList<>();
                if (!existing.contains(publicKey.trim())) {
                    existing.add(publicKey.trim());
                    Files.write(authorizedKeys, existing);
                }
                runCommand(List.of("/usr/bin/chmod", "700", sshDirectory.toString()), 10);
                runCommand(List.of("/usr/bin/chmod", "600", authorizedKeys.toString()), 10);
                Files.createDirectories(dropIn.getParent());
                String allowUsers = whitelist.stream().map(ip -> "root@" + ip).reduce((a, b) -> a + " " + b).orElse("");
                Files.writeString(dropIn, """
                        PasswordAuthentication no
                        KbdInteractiveAuthentication no
                        PubkeyAuthentication yes
                        PermitRootLogin prohibit-password
                        AllowUsers %s
                        """.formatted(allowUsers));
                runCommand(List.of("/usr/sbin/sshd", "-t"), 10);
                runCommand(List.of("/usr/bin/systemctl", "enable", "--now", "sshd"), 20);
                runCommand(List.of("/usr/bin/systemctl", "reload", "sshd"), 20);
            } catch (IOException error) {
                throw new BusinessException(500, "SSH 配置写入失败");
            }
        } else {
            try {
                Files.deleteIfExists(dropIn);
            } catch (IOException error) {
                throw new BusinessException(500, "SSH 配置删除失败");
            }
            runCommand(List.of("/usr/bin/systemctl", "disable", "--now", "sshd"), 20);
        }
        return Map.of("enabled", enabled, "whitelist", whitelist == null ? List.of() : whitelist);
    }

    public Map<String, Object> changeWebPort(int port) {
        if (port < 1 || port > 65535) throw new BusinessException(400, "Web 服务端口不合法");
        int current = number(settings().get("webPort"), 80);
        if (port == current) return Map.of("port", port, "changed", false);
        try (ServerSocket ignored = new ServerSocket()) {
            ignored.setReuseAddress(false);
            ignored.bind(new InetSocketAddress("0.0.0.0", port));
        } catch (IOException error) {
            throw new BusinessException(409, "目标端口已被占用");
        }
        Path config = Path.of("/etc/nginx/nginx.conf");
        Path backup = root().resolve("system-backups").resolve("nginx-" + FILE_TIME.format(LocalDateTime.now()) + ".conf");
        try {
            Files.createDirectories(backup.getParent());
            Files.copy(config, backup, StandardCopyOption.REPLACE_EXISTING);
            String source = Files.readString(config);
            String updated = source.replaceFirst("(?m)^(\\s*)listen\\s+" + current + "\\s*;", "$1listen       " + port + ";")
                    .replaceFirst("(?m)^(\\s*)listen\\s+\\[::\\]:" + current + "\\s*;", "$1listen       [::]:" + port + ";");
            if (updated.equals(source)) throw new BusinessException(500, "未找到当前 Nginx 监听端口");
            Files.writeString(config, updated);
            try {
                runCommand(List.of("/usr/sbin/nginx", "-t"), 15);
                runCommand(List.of("/usr/bin/systemctl", "reload", "nginx"), 20);
                Map<String, Object> configured = settings();
                configured.put("webPort", port);
                saveSettings(configured);
            } catch (Exception error) {
                Files.copy(backup, config, StandardCopyOption.REPLACE_EXISTING);
                runCommand(List.of("/usr/bin/systemctl", "reload", "nginx"), 20);
                throw error;
            }
            return Map.of("port", port, "previousPort", current, "changed", true);
        } catch (BusinessException error) {
            throw error;
        } catch (Exception error) {
            throw new BusinessException(500, "Web 服务端口修改失败：" + error.getMessage());
        }
    }

    public Map<String, Object> startCapture() {
        CaptureTask current = activeCapture.get();
        if (current != null && current.process().isAlive()) throw new BusinessException(409, "已有抓包任务正在运行");
        Path tcpdump = Files.isExecutable(Path.of("/usr/sbin/tcpdump")) ? Path.of("/usr/sbin/tcpdump") : Path.of("/usr/bin/tcpdump");
        if (!Files.isExecutable(tcpdump)) throw new BusinessException(500, "服务器未安装 tcpdump");
        Path directory = root().resolve("captures");
        Path file = directory.resolve("capture-" + FILE_TIME.format(LocalDateTime.now()) + ".pcap");
        try {
            Files.createDirectories(directory);
            Process process = new ProcessBuilder("/usr/bin/timeout", "300", tcpdump.toString(), "-i", "any",
                    "-s", "0", "-C", "100", "-W", "1", "-w", file.toString()).redirectErrorStream(true).start();
            CaptureTask task = new CaptureTask(file, process, LocalDateTime.now());
            activeCapture.set(task);
            Thread.startVirtualThread(() -> {
                try {
                    process.waitFor();
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                }
            });
            return captureMetadata(task);
        } catch (IOException error) {
            throw new BusinessException(500, "启动抓包任务失败");
        }
    }

    public Map<String, Object> stopCapture() {
        CaptureTask task = activeCapture.get();
        if (task == null || !task.process().isAlive()) throw new BusinessException(400, "当前没有运行中的抓包任务");
        task.process().destroy();
        try {
            if (!task.process().waitFor(3, TimeUnit.SECONDS)) task.process().destroyForcibly();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
        return captureMetadata(task);
    }

    public List<Map<String, Object>> captures() {
        Path directory = root().resolve("captures");
        if (!Files.isDirectory(directory)) return List.of();
        try (var files = Files.list(directory)) {
            CaptureTask current = activeCapture.get();
            return files.filter(path -> path.getFileName().toString().endsWith(".pcap"))
                    .sorted(Comparator.comparingLong(this::lastModified).reversed()).map(path -> {
                        boolean running = current != null && current.file().equals(path) && current.process().isAlive();
                        Map<String, Object> value = new LinkedHashMap<>();
                        value.put("name", path.getFileName().toString());
                        value.put("createdAt", LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(lastModified(path)),
                                java.time.ZoneId.systemDefault()).toString());
                        value.put("size", fileSize(path));
                        value.put("md5", digest(path, "MD5"));
                        value.put("status", running ? "抓包中" : "已结束");
                        value.put("maxDurationSeconds", 300);
                        value.put("maxSizeBytes", 100L * 1024 * 1024);
                        return value;
                    }).toList();
        } catch (IOException error) {
            return List.of();
        }
    }

    public FileSystemResource captureFile(String name) {
        Path base = root().resolve("captures").normalize();
        Path file = base.resolve(safeName(name)).normalize();
        if (!file.startsWith(base) || !Files.isRegularFile(file)) throw new BusinessException(404, "抓包文件不存在");
        return new FileSystemResource(file);
    }

    public Map<String, Object> uploadConfigBackup(MultipartFile file) {
        if (file == null || file.isEmpty()) throw new BusinessException(400, "请选择配置备份文件");
        if (file.getSize() > 20 * 1024 * 1024) throw new BusinessException(400, "配置备份文件不能超过 20 MB");
        try {
            Map<String, Object> parsed = objectMapper.readValue(file.getInputStream(), new TypeReference<>() {});
            if (!"CONFIG".equals(parsed.get("type"))) throw new BusinessException(400, "不是有效的配置备份文件");
            Path destination = root().resolve("config-backups").resolve("uploaded-" + System.currentTimeMillis() + ".json");
            Files.createDirectories(destination.getParent());
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(destination.toFile(), parsed);
            return fileMetadata(destination, safeName(file.getOriginalFilename()), "已校验");
        } catch (BusinessException error) {
            throw error;
        } catch (Exception error) {
            throw new BusinessException(400, "配置备份文件解析失败");
        }
    }

    public List<Map<String, Object>> dataBackups() {
        return backupFiles(root().resolve("data-backups"));
    }

    public List<Map<String, Object>> configBackups() {
        return backupFiles(root().resolve("config-backups"));
    }

    public FileSystemResource backupFile(String category, String name) {
        if (!List.of("data-backups", "config-backups").contains(category)) throw new BusinessException(400, "无效备份类型");
        Path base = root().resolve(category).normalize();
        Path file = base.resolve(safeName(name)).normalize();
        if (!file.startsWith(base) || !Files.isRegularFile(file)) throw new BusinessException(404, "备份文件不存在");
        return new FileSystemResource(file);
    }

    public FileSystemResource createLogPackage(String type) {
        if (!List.of("all", "app", "audit").contains(type)) throw new BusinessException(400, "无效日志类型");
        Path output = root().resolve("downloads").resolve("platform-logs-" + FILE_TIME.format(LocalDateTime.now()) + ".zip");
        try {
            Files.createDirectories(output.getParent());
            try (OutputStream stream = Files.newOutputStream(output); ZipOutputStream zip = new ZipOutputStream(stream)) {
                Path logs = Path.of("logs");
                if (Files.isDirectory(logs)) {
                    try (var files = Files.list(logs)) {
                        for (Path file : files.filter(Files::isRegularFile).sorted(Comparator.comparing(Path::toString)).limit(20).toList()) {
                            zip.putNextEntry(new ZipEntry(file.getFileName().toString()));
                            Files.copy(file, zip);
                            zip.closeEntry();
                        }
                    }
                }
            }
            return new FileSystemResource(output);
        } catch (IOException error) {
            throw new BusinessException(500, "日志打包失败");
        }
    }

    private Map<String, Object> createBackup(String directory, String prefix, Map<String, Object> content) {
        Path file = root().resolve(directory).resolve(prefix + "-" + FILE_TIME.format(LocalDateTime.now()) + ".json");
        writeJson(file, content);
        return fileMetadata(file, file.getFileName().toString(), "成功");
    }

    private List<Map<String, Object>> backupFiles(Path directory) {
        if (!Files.isDirectory(directory)) return List.of();
        try (var files = Files.list(directory)) {
            return files.filter(Files::isRegularFile).filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparingLong(this::lastModified).reversed())
                    .map(path -> fileMetadata(path, path.getFileName().toString(), "成功")).toList();
        } catch (IOException error) {
            throw new BusinessException(500, "读取备份记录失败");
        }
    }

    private Map<String, Object> fileMetadata(Path file, String displayName, String status) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("name", file.getFileName().toString());
        result.put("displayName", displayName);
        result.put("size", fileSize(file));
        result.put("sha256", sha256(file));
        result.put("status", status);
        result.put("createdAt", LocalDateTime.now().toString());
        return result;
    }

    private Map<String, Object> execPing(String target) {
        DiagnosticCommandResult command = runDiagnosticCommand(
                List.of(PING_EXECUTABLE, "-c", "4", "-W", "2", target), DIAGNOSTIC_TIMEOUT_SECONDS);
        return diagnosticResult(command, "目标主机可达", "Ping 探测失败", "Ping 探测超时", "服务器未安装 ping 工具或无法执行");
    }

    private Map<String, Object> traceRoute(String target) {
        List<String> command;
        if (Files.isExecutable(Path.of(TRACEPATH_EXECUTABLE))) {
            command = List.of(TRACEPATH_EXECUTABLE, "-m", "12", target);
        } else if (Files.isExecutable(Path.of(TRACEROUTE_EXECUTABLE))) {
            command = List.of(TRACEROUTE_EXECUTABLE, "-m", "12", "-w", "1", target);
        } else {
            return Map.of("success", false, "output", "服务器未安装路由跟踪工具");
        }
        return diagnosticResult(runDiagnosticCommand(command, DIAGNOSTIC_TIMEOUT_SECONDS),
                "路由跟踪完成", "路由跟踪失败", "路由跟踪超时", "服务器未安装路由跟踪工具");
    }

    private Map<String, Object> diagnosticResult(DiagnosticCommandResult command, String successFallback,
                                                  String failureMessage, String timeoutMessage, String unavailableMessage) {
        return switch (command.status()) {
            case SUCCEEDED -> Map.of("success", true,
                    "output", command.output().isBlank() ? successFallback : command.output());
            case TIMED_OUT -> Map.of("success", false, "output", timeoutMessage);
            case UNAVAILABLE -> Map.of("success", false, "output", unavailableMessage);
            default -> Map.of("success", false, "output", failureMessage);
        };
    }

    protected DiagnosticCommandResult runDiagnosticCommand(List<String> command, long timeoutSeconds) {
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(1, TimeUnit.SECONDS);
                return new DiagnosticCommandResult(DiagnosticCommandStatus.TIMED_OUT, "");
            }
            String output = new String(process.getInputStream().readNBytes(DIAGNOSTIC_OUTPUT_LIMIT), StandardCharsets.UTF_8).trim();
            return new DiagnosticCommandResult(
                    process.exitValue() == 0 ? DiagnosticCommandStatus.SUCCEEDED : DiagnosticCommandStatus.FAILED,
                    output);
        } catch (java.io.IOException error) {
            return new DiagnosticCommandResult(DiagnosticCommandStatus.UNAVAILABLE, "");
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return new DiagnosticCommandResult(DiagnosticCommandStatus.FAILED, "");
        }
    }

    protected enum DiagnosticCommandStatus {
        SUCCEEDED, FAILED, TIMED_OUT, UNAVAILABLE
    }

    protected record DiagnosticCommandResult(DiagnosticCommandStatus status, String output) {
    }

    private Map<String, Object> captureMetadata(CaptureTask task) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("name", task.file().getFileName().toString());
        value.put("createdAt", task.startedAt().toString());
        value.put("size", fileSize(task.file()));
        value.put("md5", Files.isRegularFile(task.file()) ? digest(task.file(), "MD5") : "");
        value.put("status", task.process().isAlive() ? "抓包中" : "已结束");
        value.put("maxDurationSeconds", 300);
        value.put("maxSizeBytes", 100L * 1024 * 1024);
        return value;
    }

    private void restoreCallLogs(List<Map<String, Object>> rows) {
        try {
            jdbcTemplate.update("DELETE FROM sec_api_call_log");
            for (Map<String, Object> row : rows) {
                jdbcTemplate.update("""
                        INSERT INTO sec_api_call_log
                        (id, api_id, call_type, request_param, response_status, cost_time, error_msg, operator,
                         call_time, create_time, update_time, deleted)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, field(row, "id"), field(row, "api_id"), field(row, "call_type"),
                        field(row, "request_param"), field(row, "response_status"), field(row, "cost_time"),
                        field(row, "error_msg"), field(row, "operator"), field(row, "call_time"),
                        field(row, "create_time"), field(row, "update_time"), field(row, "deleted"));
            }
        } catch (Exception error) {
            throw new BusinessException(500, "接口调用日志恢复失败");
        }
    }

    private void restorePolicy(Map<String, Object> row) {
        jdbcTemplate.update("""
                UPDATE sec_system_policy SET password_length=?, login_attempts=?, session_timeout=?,
                strong_password=?, audit_enabled=?
                """, field(row, "password_length"), field(row, "login_attempts"), field(row, "session_timeout"),
                field(row, "strong_password"), field(row, "audit_enabled"));
    }

    private Object field(Map<String, Object> row, String key) {
        if (row.containsKey(key)) return row.get(key);
        String camel = java.util.Arrays.stream(key.split("_")).reduce((left, right) ->
                left + Character.toUpperCase(right.charAt(0)) + right.substring(1)).orElse(key);
        return row.get(camel);
    }

    private Path checkedBackup(String category, String name) {
        Path base = root().resolve(category).normalize();
        Path file = base.resolve(safeName(name)).normalize();
        if (!file.startsWith(base) || !Files.isRegularFile(file)) throw new BusinessException(404, "备份文件不存在");
        return file;
    }

    private long deleteOldFiles(Path directory, int days) {
        if (!Files.isDirectory(directory)) return 0;
        long cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(days);
        try (var paths = Files.list(directory)) {
            long[] count = {0};
            paths.filter(Files::isRegularFile).filter(path -> lastModified(path) < cutoff).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                    count[0]++;
                } catch (IOException ignored) {
                }
            });
            return count[0];
        } catch (IOException ignored) {
            return 0;
        }
    }

    private String runCommand(List<String> command, int timeoutSeconds) {
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw new BusinessException(500, "系统命令执行超时");
            }
            String output = new String(process.getInputStream().readNBytes(64 * 1024));
            if (process.exitValue() != 0) throw new BusinessException(500, output.isBlank() ? "系统命令执行失败" : output);
            return output;
        } catch (BusinessException error) {
            throw error;
        } catch (Exception error) {
            throw new BusinessException(500, "系统命令执行失败：" + error.getMessage());
        }
    }

    private int number(Object value, int fallback) {
        if (value instanceof Number number) return number.intValue();
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private double percent(long used, long total) {
        return total <= 0 ? 0 : used * 100.0 / total;
    }

    private String digest(Path path, String algorithm) {
        try {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            try (InputStream input = new DigestInputStream(Files.newInputStream(path), digest)) {
                input.transferTo(OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (Exception error) {
            return "";
        }
    }

    private String digest(InputStream stream, String algorithm) {
        try (InputStream input = stream) {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            try (DigestInputStream digestStream = new DigestInputStream(input, digest)) {
                digestStream.transferTo(OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (Exception error) {
            return "";
        }
    }

    private Map<String, Object> defaultSettings() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ntpServer", "ntp.aliyun.com");
        result.put("autoTimeSync", false);
        result.put("onlineDataThreshold", 70);
        result.put("logRetentionDays", 180);
        result.put("backupDataThreshold", 25);
        result.put("totalDataThreshold", 95);
        result.put("backupEnabled", false);
        result.put("backupProtocol", "FTP");
        result.put("backupServer", "");
        result.put("backupDaysAgo", 2);
        result.put("backupTime", "02:00");
        result.put("compressionLevel", 3);
        result.put("webPort", 80);
        result.put("sshEnabled", false);
        return result;
    }

    private boolean validIpOrCidr(String value) {
        if (value == null) return false;
        return value.matches("(?:\\d{1,3}\\.){3}\\d{1,3}(?:/(?:[0-9]|[12][0-9]|3[0-2]))?");
    }

    private void writeJson(Path file, Object value) {
        try {
            Files.createDirectories(file.getParent());
            Path temp = Files.createTempFile(file.getParent(), "write-", ".tmp");
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(temp.toFile(), value);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException error) {
            throw new BusinessException(500, "保存维护数据失败");
        }
    }

    private Path root() {
        return Path.of(dataDir).toAbsolutePath().normalize();
    }

    private String safeName(String name) {
        String value = name == null ? "unnamed" : Path.of(name).getFileName().toString();
        return value.replaceAll("[^A-Za-z0-9._\\-\\u4e00-\\u9fa5]", "_");
    }

    private long count(String table) {
        try {
            Long value = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE deleted = 0", Long.class);
            return value == null ? 0 : value;
        } catch (Exception ignored) {
            return 0;
        }
    }

    private List<Map<String, Object>> querySafely(String sql) {
        try {
            return jdbcTemplate.queryForList(sql);
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private long directorySize(Path directory) {
        if (!Files.isDirectory(directory)) return 0;
        try (var paths = Files.walk(directory)) {
            return paths.filter(Files::isRegularFile).mapToLong(this::fileSize).sum();
        } catch (IOException ignored) {
            return 0;
        }
    }

    private long fileSize(Path path) {
        try {
            return Files.size(path);
        } catch (IOException ignored) {
            return 0;
        }
    }

    private long lastModified(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException ignored) {
            return 0;
        }
    }

    private String sha256(Path path) {
        return digest(path, "SHA-256");
    }

    private record CaptureTask(Path file, Process process, LocalDateTime startedAt) {}
}
