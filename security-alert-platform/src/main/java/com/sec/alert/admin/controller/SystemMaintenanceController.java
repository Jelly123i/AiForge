package com.sec.alert.admin.controller;

import com.sec.alert.admin.service.SystemMaintenanceService;
import com.sec.alert.admin.service.SysRoleService;
import com.sec.alert.admin.service.SysUserService;
import com.sec.alert.admin.upgrade.SoftwareUpgradeService;
import com.sec.alert.core.common.Result;
import com.sun.management.OperatingSystemMXBean;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/system/maintenance")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class SystemMaintenanceController {
    private final SystemMaintenanceService maintenanceService;
    private final SoftwareUpgradeService upgradeService;
    private final SysUserService userService;
    private final SysRoleService roleService;

    @GetMapping("/status")
    public Result<Map<String, Object>> status() {
        OperatingSystemMXBean os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        File root = new File("/");
        long totalMemory = os.getTotalMemorySize();
        long freeMemory = os.getFreeMemorySize();
        long totalSwap = os.getTotalSwapSpaceSize();
        long freeSwap = os.getFreeSwapSpaceSize();
        long totalDisk = root.getTotalSpace();
        long freeDisk = root.getUsableSpace();
        long[] network = readNetworkCounters();
        long[] diskIo = readDiskCounters();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("currentTime", Instant.now().toEpochMilli());
        data.put("timezone", ZoneId.systemDefault().getId());
        data.put("uptimeSeconds", ManagementFactory.getRuntimeMXBean().getUptime() / 1000);
        data.put("hostname", hostname());
        data.put("osName", os.getName());
        data.put("osVersion", os.getVersion());
        data.put("architecture", os.getArch());
        data.put("processors", os.getAvailableProcessors());
        data.put("cpuPercent", percent(os.getCpuLoad()));
        data.put("memoryPercent", percent(totalMemory - freeMemory, totalMemory));
        data.put("swapPercent", percent(totalSwap - freeSwap, totalSwap));
        data.put("diskPercent", percent(totalDisk - freeDisk, totalDisk));
        data.put("totalMemoryBytes", totalMemory);
        data.put("freeMemoryBytes", freeMemory);
        data.put("totalSwapBytes", totalSwap);
        data.put("freeSwapBytes", freeSwap);
        data.put("totalDiskBytes", totalDisk);
        data.put("freeDiskBytes", freeDisk);
        data.put("networkReceiveBytes", network[0]);
        data.put("networkTransmitBytes", network[1]);
        data.put("diskReadBytes", diskIo[0]);
        data.put("diskWriteBytes", diskIo[1]);
        data.put("productVersion", upgradeService.currentVersion());
        return Result.success(data);
    }

    @GetMapping("/settings")
    public Result<Map<String, Object>> settings() {
        return Result.success(maintenanceService.settings());
    }

    @PutMapping("/settings")
    public Result<Map<String, Object>> saveSettings(@RequestBody Map<String, Object> settings) {
        return Result.success(maintenanceService.saveSettings(settings));
    }

    @GetMapping("/cleanup/analysis")
    public Result<Map<String, Object>> cleanupAnalysis() {
        return Result.success(maintenanceService.cleanupAnalysis());
    }

    @PostMapping("/diagnostic")
    public Result<Map<String, Object>> diagnostic(@RequestBody DiagnosticRequest request) {
        return Result.success(maintenanceService.diagnose(request.type(), request.target(), request.port()));
    }

    @GetMapping("/upgrade/capabilities")
    public Result<Map<String, Object>> upgradeCapabilities() {
        return Result.success(upgradeService.capabilities());
    }

    @PostMapping(value = "/upgrade/package", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<Map<String, Object>> uploadUpgrade(Authentication authentication, HttpServletRequest servletRequest,
                                                     @RequestPart("file") MultipartFile file) {
        requireCurrentAdmin(authentication);
        return Result.success(upgradeService.store(file, authentication.getName(), servletRequest.getRemoteAddr()));
    }

    @GetMapping("/upgrade/packages")
    public Result<List<Map<String, Object>>> upgradePackages() {
        return Result.success(upgradeService.packages());
    }

    @GetMapping("/upgrade/package/{packageId}/preflight")
    public Result<Map<String, Object>> upgradePreflight(@PathVariable String packageId) {
        return Result.success(upgradeService.preflight(packageId));
    }

    @PostMapping("/upgrade/package/{packageId}/execute")
    public Result<Map<String, Object>> executeUpgrade(Authentication authentication, HttpServletRequest servletRequest,
                                                       @PathVariable String packageId,
                                                       @RequestBody UpgradeConfirmRequest request) {
        authorize(authentication, new ConfirmRequest(request.password(), request.confirmation()), "EXECUTE_UPGRADE");
        return Result.success(upgradeService.execute(packageId, authentication.getName(),
                servletRequest.getRemoteAddr(), request.reason(), request.changeTicket()));
    }

    @DeleteMapping("/upgrade/package/{packageId}")
    public Result<Map<String, Object>> deleteUpgradePackage(Authentication authentication,
                                                             HttpServletRequest servletRequest,
                                                             @PathVariable String packageId,
                                                             @RequestBody UpgradeConfirmRequest request) {
        authorize(authentication, new ConfirmRequest(request.password(), request.confirmation()),
                "DELETE_UPGRADE_PACKAGE");
        return Result.success(upgradeService.deletePackage(packageId, authentication.getName(),
                servletRequest.getRemoteAddr()));
    }

    @GetMapping("/upgrade/jobs")
    public Result<List<Map<String, Object>>> upgradeJobs() {
        return Result.success(upgradeService.jobs());
    }

    @GetMapping("/upgrade/jobs/{jobId}")
    public Result<Map<String, Object>> upgradeJob(@PathVariable String jobId) {
        return Result.success(upgradeService.job(jobId));
    }

    @PostMapping("/upgrade/jobs/{jobId}/rollback")
    public Result<Map<String, Object>> rollbackUpgrade(Authentication authentication, HttpServletRequest servletRequest,
                                                        @PathVariable String jobId,
                                                        @RequestBody UpgradeConfirmRequest request) {
        authorize(authentication, new ConfirmRequest(request.password(), request.confirmation()), "ROLLBACK_UPGRADE");
        return Result.success(upgradeService.rollback(jobId, authentication.getName(),
                servletRequest.getRemoteAddr(), request.reason(), request.changeTicket()));
    }

    @PostMapping("/backup/data")
    public Result<Map<String, Object>> createDataBackup() {
        return Result.success(maintenanceService.createDataBackup());
    }

    @GetMapping("/backup/data")
    public Result<List<Map<String, Object>>> dataBackups() {
        return Result.success(maintenanceService.dataBackups());
    }

    @PostMapping("/backup/config")
    public Result<Map<String, Object>> createConfigBackup(@RequestBody Map<String, Object> config) {
        return Result.success(maintenanceService.createConfigBackup(config));
    }

    @PostMapping(value = "/backup/config/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<Map<String, Object>> uploadConfigBackup(@RequestPart("file") MultipartFile file) {
        return Result.success(maintenanceService.uploadConfigBackup(file));
    }

    @GetMapping("/backup/config")
    public Result<List<Map<String, Object>>> configBackups() {
        return Result.success(maintenanceService.configBackups());
    }

    @GetMapping("/backup/{category}/{name}")
    public ResponseEntity<FileSystemResource> downloadBackup(@PathVariable String category, @PathVariable String name) {
        return download(maintenanceService.backupFile(category, name));
    }

    @GetMapping("/logs/download")
    public ResponseEntity<FileSystemResource> downloadLogs(@RequestParam(defaultValue = "all") String type) {
        return download(maintenanceService.createLogPackage(type));
    }

    @PostMapping("/time/sync")
    public Result<Map<String, Object>> syncTime(Authentication authentication, @RequestBody ConfirmRequest request) {
        authorize(authentication, request, "TIME_SYNC");
        return Result.success(maintenanceService.syncTime());
    }

    @PostMapping("/cleanup/execute")
    public Result<Map<String, Object>> cleanup(Authentication authentication, @RequestBody ConfirmRequest request) {
        authorize(authentication, request, "DELETE_EXPIRED_DATA");
        return Result.success(maintenanceService.cleanupBusinessData());
    }

    @PostMapping("/backup/data/{name}/restore")
    public Result<Map<String, Object>> restoreData(Authentication authentication, @PathVariable String name,
                                                   @RequestBody ConfirmRequest request) {
        authorize(authentication, request, "RESTORE_DATA");
        return Result.success(maintenanceService.restoreDataBackup(name));
    }

    @PostMapping("/backup/config/{name}/restore")
    public Result<Map<String, Object>> restoreConfig(Authentication authentication, @PathVariable String name,
                                                     @RequestBody ConfirmRequest request) {
        authorize(authentication, request, "RESTORE_CONFIG");
        return Result.success(maintenanceService.restoreConfigBackup(name));
    }

    @PostMapping("/capture/start")
    public Result<Map<String, Object>> startCapture(Authentication authentication, @RequestBody ConfirmRequest request) {
        authorize(authentication, request, "START_CAPTURE");
        return Result.success(maintenanceService.startCapture());
    }

    @PostMapping("/capture/stop")
    public Result<Map<String, Object>> stopCapture() {
        return Result.success(maintenanceService.stopCapture());
    }

    @GetMapping("/captures")
    public Result<List<Map<String, Object>>> captures() {
        return Result.success(maintenanceService.captures());
    }

    @GetMapping("/capture/{name}")
    public ResponseEntity<FileSystemResource> downloadCapture(@PathVariable String name) {
        return download(maintenanceService.captureFile(name));
    }

    @PostMapping("/device/power/{action}")
    public Result<Map<String, Object>> power(Authentication authentication, @PathVariable String action,
                                             @RequestBody ConfirmRequest request) {
        authorize(authentication, request, "reboot".equals(action) ? "REBOOT" : "POWER_OFF");
        return Result.success(maintenanceService.schedulePowerAction(action));
    }

    @PostMapping("/device/factory-reset")
    public Result<Map<String, Object>> factoryReset(Authentication authentication, @RequestBody ConfirmRequest request) {
        authorize(authentication, request, "FACTORY_RESET");
        return Result.success(maintenanceService.factoryReset());
    }

    @PutMapping("/device/ssh")
    public Result<Map<String, Object>> configureSsh(Authentication authentication, @RequestBody SshRequest request) {
        authorize(authentication, new ConfirmRequest(request.password(), request.confirmation()),
                request.enabled() ? "ENABLE_SSH" : "DISABLE_SSH");
        return Result.success(maintenanceService.configureSsh(request.enabled(), request.publicKey(), request.whitelist()));
    }

    @PutMapping("/device/web-port")
    public Result<Map<String, Object>> changeWebPort(Authentication authentication, @RequestBody WebPortRequest request) {
        authorize(authentication, new ConfirmRequest(request.password(), request.confirmation()), "CHANGE_WEB_PORT");
        return Result.success(maintenanceService.changeWebPort(request.port()));
    }

    private void authorize(Authentication authentication, ConfirmRequest request, String phrase) {
        requireCurrentAdmin(authentication);
        if (request == null || !phrase.equals(request.confirmation())) {
            throw new com.sec.alert.core.common.BusinessException(400, "二次确认口令不正确");
        }
        userService.verifySensitivePassword(authentication.getName(), request.password());
    }

    private void requireCurrentAdmin(Authentication authentication) {
        if (authentication == null) {
            throw new com.sec.alert.core.common.BusinessException(401, "登录状态已失效");
        }
        var user = userService.findByUsername(authentication.getName());
        if (user == null || !Integer.valueOf(1).equals(user.getStatus())
                || !roleService.hasRole(user.getId(), "ADMIN")) {
            throw new com.sec.alert.core.common.BusinessException(403, "当前账号不再具备系统升级权限");
        }
    }

    private ResponseEntity<FileSystemResource> download(FileSystemResource resource) {
        String filename = resource.getFilename() == null ? "download.bin" : resource.getFilename();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(filename, StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(resource);
    }

    public record DiagnosticRequest(String type, String target, Integer port) {}
    public record ConfirmRequest(String password, String confirmation) {}
    public record UpgradeConfirmRequest(String password, String confirmation, String reason, String changeTicket) {}
    public record SshRequest(boolean enabled, String publicKey, List<String> whitelist, String password, String confirmation) {}
    public record WebPortRequest(int port, String password, String confirmation) {}

    private double percent(double value) {
        return value < 0 ? 0 : Math.round(value * 1000.0) / 10.0;
    }

    private double percent(long used, long total) {
        return total <= 0 ? 0 : Math.round(used * 1000.0 / total) / 10.0;
    }

    private String hostname() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception ignored) {
            return "unknown";
        }
    }

    private long[] readNetworkCounters() {
        try {
            long receive = 0;
            long transmit = 0;
            for (String line : Files.readAllLines(Path.of("/proc/net/dev"))) {
                if (!line.contains(":")) continue;
                String[] sides = line.trim().split(":", 2);
                if ("lo".equals(sides[0].trim())) continue;
                String[] values = sides[1].trim().split("\\s+");
                receive += Long.parseLong(values[0]);
                transmit += Long.parseLong(values[8]);
            }
            return new long[]{receive, transmit};
        } catch (Exception ignored) {
            return new long[]{0, 0};
        }
    }

    private long[] readDiskCounters() {
        try {
            List<String> lines = Files.readAllLines(Path.of("/proc/diskstats"));
            boolean hasDeviceMapper = lines.stream().anyMatch(line -> line.trim().split("\\s+")[2].startsWith("dm-"));
            long readSectors = 0;
            long writeSectors = 0;
            for (String line : lines) {
                String[] values = line.trim().split("\\s+");
                if (values.length < 10) continue;
                String device = values[2];
                boolean selected = hasDeviceMapper
                        ? device.startsWith("dm-")
                        : device.matches("(sd[a-z]+|vd[a-z]+|xvd[a-z]+|nvme\\d+n\\d+)");
                if (!selected) continue;
                readSectors += Long.parseLong(values[5]);
                writeSectors += Long.parseLong(values[9]);
            }
            return new long[]{readSectors * 512, writeSectors * 512};
        } catch (Exception ignored) {
            return new long[]{0, 0};
        }
    }
}
