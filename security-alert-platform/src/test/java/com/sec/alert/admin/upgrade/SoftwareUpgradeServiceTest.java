package com.sec.alert.admin.upgrade;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sec.alert.core.common.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.FileSystemException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class SoftwareUpgradeServiceTest {
    private static final String PACKAGE_ID = "release-service-1.1.0";

    @TempDir
    Path temporaryDirectory;

    private ObjectMapper objectMapper;
    private UpgradeProperties properties;
    private SoftwareUpgradeService service;

    @BeforeEach
    void setUp() throws Exception {
        objectMapper = new ObjectMapper();
        properties = new UpgradeProperties();
        properties.setCurrentVersion("V1.0.0");
        properties.setDispatcherEnabled(true);
        properties.setMaxPackageBytes(10 * 1024 * 1024);
        properties.setMaxWebBytes(10 * 1024 * 1024);
        properties.setMaxWebEntries(100);
        properties.setMinimumFreeBytes(0);
        service = newService();
        writeHeartbeat(java.time.Instant.now());
    }

    @Test
    void staleRunnerHeartbeatBlocksPreflightAndCapabilities() throws Exception {
        storeValidPackage();
        writeHeartbeat(java.time.Instant.now().minusSeconds(3600));

        Map<String, Object> preflight = service.preflight(PACKAGE_ID);
        Map<String, Object> capabilities = service.capabilities();

        assertEquals(Boolean.FALSE, preflight.get("ready"));
        assertEquals("FAIL", checksByCode(preflight).get("UPGRADE_AGENT").get("status"));
        assertEquals(Boolean.FALSE, capabilities.get("runnerReady"));
        assertEquals(Boolean.TRUE, capabilities.get("dispatcherEnabled"));

        writeHeartbeat(java.time.Instant.now());
        assertEquals(Boolean.TRUE, service.preflight(PACKAGE_ID).get("ready"));
        assertEquals(Boolean.TRUE, service.capabilities().get("runnerReady"));
    }

    @Test
    void futureRunnerHeartbeatBlocksPreflightAndCapabilities() throws Exception {
        storeValidPackage();
        writeHeartbeat(java.time.Instant.parse("2099-01-01T00:00:00Z"));

        Map<String, Object> preflight = service.preflight(PACKAGE_ID);

        assertEquals(Boolean.FALSE, service.capabilities().get("runnerReady"));
        assertEquals("FAIL", checksByCode(preflight).get("UPGRADE_AGENT").get("status"));
    }

    @Test
    void malformedRunnerHeartbeatBlocksPreflightAndCapabilities() throws Exception {
        storeValidPackage();
        Path heartbeat = temporaryDirectory.resolve("maintenance/upgrade/runner-heartbeat.json");
        Files.writeString(heartbeat, "{not json");

        assertRunnerUnavailable();
    }

    @Test
    void missingRunnerHeartbeatBlocksPreflightAndCapabilities() throws Exception {
        storeValidPackage();
        Files.delete(temporaryDirectory.resolve("maintenance/upgrade/runner-heartbeat.json"));

        assertRunnerUnavailable();
    }

    @Test
    void runnerHeartbeatWithoutAtBlocksPreflightAndCapabilities() throws Exception {
        storeValidPackage();
        Path heartbeat = temporaryDirectory.resolve("maintenance/upgrade/runner-heartbeat.json");
        objectMapper.writeValue(heartbeat.toFile(), Map.of("schemaVersion", 1, "runner", "sec-alert-updater"));

        assertRunnerUnavailable();
    }

    @Test
    void relativeDataDirectoryUsesDeterministicWorkingDirectoryInsteadOfHeartbeatPath() {
        Path unrelatedHeartbeat = temporaryDirectory.resolve("unrelated/upgrade/runner-heartbeat.json");
        properties.setHeartbeatFile(unrelatedHeartbeat.toString());
        ReflectionTestUtils.setField(service, "dataDir", "data/maintenance");

        Path root = ReflectionTestUtils.invokeMethod(service, "root");

        assertEquals(Path.of("data/maintenance").toAbsolutePath().normalize(), root);
        assertFalse(root.startsWith(unrelatedHeartbeat.getParent().getParent()));
    }

    @Test
    void heartbeatConfiguredOutsideUpgradeRootFailsClosed() throws Exception {
        Path externalHeartbeat = temporaryDirectory.resolve("external/runner-heartbeat.json");
        Files.createDirectories(externalHeartbeat.getParent());
        objectMapper.writeValue(externalHeartbeat.toFile(), Map.of(
                "schemaVersion", 1,
                "runner", "untrusted-runner",
                "at", java.time.Instant.now().toString()));
        properties.setHeartbeatFile(externalHeartbeat.toString());

        Map<String, Object> capabilities = service.capabilities();

        assertEquals(Boolean.FALSE, capabilities.get("runnerReady"));
        assertEquals(null, capabilities.get("runnerHeartbeatAt"));
    }

    @Test
    void versionConfiguredOutsideUpgradeRootCannotOverrideInstalledVersion() throws Exception {
        Path externalVersion = temporaryDirectory.resolve("external/version.txt");
        Files.createDirectories(externalVersion.getParent());
        Files.writeString(externalVersion, "V9.9.9");
        properties.setVersionFile(externalVersion.toString());

        assertEquals("V1.0.0", service.currentVersion());
    }

    @Test
    void heartbeatConfiguredThroughSymlinkedParentOutsideUpgradeRootFailsClosed() throws Exception {
        Path externalDirectory = temporaryDirectory.resolve("external-heartbeat");
        Files.createDirectories(externalDirectory);
        objectMapper.writeValue(externalDirectory.resolve("runner-heartbeat.json").toFile(), Map.of(
                "schemaVersion", 1,
                "runner", "untrusted-runner",
                "at", java.time.Instant.now().toString()));
        Path link = temporaryDirectory.resolve("maintenance/upgrade/external-link");
        createDirectoryLink(link, externalDirectory);
        try {
            properties.setHeartbeatFile(link.resolve("runner-heartbeat.json").toString());

            Map<String, Object> capabilities = service.capabilities();

            assertEquals(Boolean.FALSE, capabilities.get("runnerReady"));
            assertEquals(null, capabilities.get("runnerHeartbeatAt"));
        } finally {
            removeDirectoryLink(link);
        }
    }

    @Test
    void versionConfiguredThroughSymlinkedParentOutsideUpgradeRootFailsClosed() throws Exception {
        Path externalDirectory = temporaryDirectory.resolve("external-version");
        Files.createDirectories(externalDirectory);
        Files.writeString(externalDirectory.resolve("version.txt"), "V9.9.9");
        Path link = temporaryDirectory.resolve("maintenance/upgrade/external-link");
        createDirectoryLink(link, externalDirectory);
        try {
            properties.setVersionFile(link.resolve("version.txt").toString());

            assertEquals("V1.0.0", service.currentVersion());
        } finally {
            removeDirectoryLink(link);
        }
    }

    @Test
    void orphanedLockFromInterruptedCreateJobIsRecoveredImmediately() throws Exception {
        Path lock = temporaryDirectory.resolve("maintenance/upgrade/active-job.lock");
        Files.createDirectories(lock.getParent());
        Files.writeString(lock, java.util.UUID.randomUUID().toString());

        service.jobs();

        assertFalse(Files.exists(lock));
    }

    @Test
    void abandonedStagingDirectoryIsSwept() throws Exception {
        Path staging = temporaryDirectory.resolve("maintenance/upgrade/.staging-" + java.util.UUID.randomUUID());
        Files.createDirectories(staging);
        Files.writeString(staging.resolve("request.json"), "{}");
        var attributes = Files.getFileAttributeView(staging, java.nio.file.attribute.BasicFileAttributeView.class);
        attributes.setTimes(java.nio.file.attribute.FileTime.from(java.time.Instant.now().minusSeconds(3600)),
                null, null);

        service.jobs();

        assertFalse(Files.exists(staging));
    }

    @Test
    void staleActivationGenerationLosesRollbackEligibility() throws Exception {
        storeValidPackage();
        Map<String, Object> install = service.execute(
                PACKAGE_ID, "admin", "127.0.0.1", "production deployment", "CHG-1001");
        String jobId = String.valueOf(install.get("jobId"));
        markTerminal(install, "SUCCEEDED", "release-v1", "release-v2");
        properties.setCurrentVersion("V1.1.0");
        assertTrue(Boolean.TRUE.equals(service.job(jobId).get("rollbackAvailable")));

        // 同版本再次部署后，激活世代切换到新任务，旧任务必须失去回滚资格
        writeInstalledVersion("V1.1.0", "release-v2", java.util.UUID.randomUUID().toString());

        assertFalse(Boolean.TRUE.equals(service.job(jobId).get("rollbackAvailable")));
        BusinessException error = assertThrows(BusinessException.class, () -> service.rollback(
                jobId, "admin", "127.0.0.1", "rollback stale generation", "CHG-1004"));
        assertEquals(409, error.getCode());
        assertTrue(error.getMessage().contains("激活世代"));
    }

    @Test
    void succeededInstallRequiresMatchingInstalledReleaseAsWellAsJobId() throws Exception {
        storeValidPackage();
        Map<String, Object> install = service.execute(
                PACKAGE_ID, "admin", "127.0.0.1", "production deployment", "CHG-1001");
        String jobId = String.valueOf(install.get("jobId"));
        markTerminal(install, "SUCCEEDED", "release-v1", "release-v2");
        properties.setCurrentVersion("V1.1.0");
        writeInstalledVersion("V1.1.0", "release-from-another-deployment", jobId);

        assertFalse(Boolean.TRUE.equals(service.job(jobId).get("rollbackAvailable")));
        BusinessException error = assertThrows(BusinessException.class, () -> service.rollback(
                jobId, "admin", "127.0.0.1", "rollback wrong release", "CHG-1002"));
        assertEquals(409, error.getCode());
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "ROLLBACK_FAILED"})
    void unsuccessfulInstallRollbackRequiresCurrentVersionAndRelease(String terminalStatus) throws Exception {
        storeValidPackage();
        Map<String, Object> install = service.execute(
                PACKAGE_ID, "admin", "127.0.0.1", "production deployment", "CHG-1001");
        String jobId = String.valueOf(install.get("jobId"));
        markTerminal(install, terminalStatus, "release-v1", "release-v2");
        properties.setCurrentVersion("V1.0.0");
        writeInstalledVersion("V1.0.0", "release-v2", jobId);

        assertFalse(Boolean.TRUE.equals(service.job(jobId).get("rollbackAvailable")));

        properties.setCurrentVersion("V1.1.0");
        writeInstalledVersion("V1.1.0", "release-v2", jobId);

        assertTrue(Boolean.TRUE.equals(service.job(jobId).get("rollbackAvailable")));
    }

    @Test
    void storedPackagePassesProductionPreflight() throws Exception {
        Map<String, Object> metadata = storeValidPackage();

        Map<String, Object> preflight = service.preflight(PACKAGE_ID);

        assertEquals(PACKAGE_ID, metadata.get("packageId"));
        assertEquals("VERIFIED", metadata.get("status"));
        assertFalse(Boolean.TRUE.equals(metadata.get("signatureValid")));
        assertEquals(Boolean.TRUE, preflight.get("ready"));
        assertEquals("V1.0.0", preflight.get("fromVersion"));
        assertEquals("V1.1.0", preflight.get("targetVersion"));
        assertEquals(Boolean.FALSE, preflight.get("signatureValid"));

        Map<String, Map<String, Object>> checks = checksByCode(preflight);
        assertEquals("PASS", checks.get("PACKAGE_INTEGRITY").get("status"));
        assertEquals("PASS", checks.get("PUBLISHER_SIGNATURE").get("status"));
        assertEquals("PASS", checks.get("VERSION_COMPATIBILITY").get("status"));
        assertEquals("PASS", checks.get("UPGRADE_AGENT").get("status"));
        assertEquals("PASS", checks.get("EXCLUSIVE_LOCK").get("status"));
    }

    @Test
    void identicalUploadRepairsMetadataMissingAfterInterruptedCommit() throws Exception {
        Map<String, Object> first = storeValidPackage();
        Path metadata = temporaryDirectory.resolve(
                "maintenance/upgrade/packages/" + PACKAGE_ID + ".json");
        Files.delete(metadata);

        Map<String, Object> repaired = storeValidPackage();

        assertTrue(Files.isRegularFile(metadata));
        assertEquals(first.get("sha256"), repaired.get("sha256"));
        assertEquals(PACKAGE_ID, repaired.get("packageId"));
        assertEquals(Boolean.TRUE, service.preflight(PACKAGE_ID).get("ready"));
    }

    @Test
    void samePackageIdWithDifferentBytesIsRejectedAfterMetadataIsInterrupted() throws Exception {
        storeValidPackage();
        Path packageBytes = temporaryDirectory.resolve(
                "maintenance/upgrade/packages/" + PACKAGE_ID + ".zip");
        String originalSha256 = sha256(packageBytes);
        Files.delete(temporaryDirectory.resolve("maintenance/upgrade/packages/" + PACKAGE_ID + ".json"));

        BusinessException error = assertThrows(BusinessException.class, () -> storePackage(
                PACKAGE_ID, Map.of("releaseNotes", "different package content")));

        assertEquals(409, error.getCode());
        assertEquals(originalSha256, sha256(packageBytes));
        assertFalse(Files.exists(temporaryDirectory.resolve("maintenance/upgrade/packages/" + PACKAGE_ID + ".json")));
    }

    @Test
    void deletingPackageRefusesQueuedAndRunningJobsUsingItsQueueFiles() throws Exception {
        storeValidPackage();
        Map<String, Object> queued = service.execute(
                PACKAGE_ID, "admin", "127.0.0.1", "production deployment", "CHG-1001");
        String jobId = String.valueOf(queued.get("jobId"));

        assertPackageDeletionBlocked();

        Path status = temporaryDirectory.resolve("maintenance/upgrade/jobs")
                .resolve(jobId).resolve("status.json");
        objectMapper.writeValue(status.toFile(), Map.of(
                "jobId", jobId, "status", "RUNNING", "phase", "INSTALL", "progress", 50));

        assertPackageDeletionBlocked();
    }

    @Test
    void databaseMigrationIsBlockedUntilBackupCapabilityIsEnabled() throws Exception {
        String packageId = "release-db-migration-1.1.0";
        storePackage(packageId, Map.of("databaseMigration", true));

        Map<String, Object> blocked = service.preflight(packageId);

        assertEquals(Boolean.FALSE, blocked.get("ready"));
        assertEquals("FAIL", checksByCode(blocked).get("DATABASE_BACKUP").get("status"));

        properties.setDatabaseBackupEnabled(true);
        Map<String, Object> allowed = service.preflight(packageId);

        assertEquals(Boolean.TRUE, allowed.get("ready"));
        assertEquals("PASS", checksByCode(allowed).get("DATABASE_BACKUP").get("status"));
    }

    @Test
    void executionRequiresAuditableReasonAndChangeTicket() throws Exception {
        storeValidPackage();

        BusinessException missingReason = assertThrows(BusinessException.class, () -> service.execute(
                PACKAGE_ID, "admin", "127.0.0.1", "", "CHG-1001"));
        BusinessException missingTicket = assertThrows(BusinessException.class, () -> service.execute(
                PACKAGE_ID, "admin", "127.0.0.1", "production deployment", ""));

        assertEquals(400, missingReason.getCode());
        assertEquals(400, missingTicket.getCode());
    }

    @Test
    void rollbackJobCannotItselfBecomeAnotherRollbackSource() throws Exception {
        storeValidPackage();
        Map<String, Object> install = service.execute(
                PACKAGE_ID, "admin", "127.0.0.1", "production deployment", "CHG-1001");
        markTerminal(install, "SUCCEEDED", "release-v1", "release-v2");
        properties.setCurrentVersion("V1.1.0");

        Map<String, Object> rollback = service.rollback(
                String.valueOf(install.get("jobId")), "admin", "127.0.0.1",
                "rollback deployment", "CHG-1002");
        markTerminal(rollback, "SUCCEEDED", "release-v2", "release-v1");

        BusinessException error = assertThrows(BusinessException.class, () -> service.rollback(
                String.valueOf(rollback.get("jobId")), "admin", "127.0.0.1",
                "rollback the rollback", "CHG-1003"));

        assertEquals(409, error.getCode());
        assertTrue(error.getMessage().contains("安装任务"));
    }

    @Test
    void activeJobLockAllowsOnlyOneConcurrentExecutionAcrossServiceInstances() throws Exception {
        storeValidPackage();
        SoftwareUpgradeService competingService = newService();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        ExecutionOutcome first;
        ExecutionOutcome second;
        try {
            Future<ExecutionOutcome> firstFuture = executor.submit(
                    () -> executeWhenReleased(service, ready, start, "CHG-1001"));
            Future<ExecutionOutcome> secondFuture = executor.submit(
                    () -> executeWhenReleased(competingService, ready, start, "CHG-1002"));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            first = firstFuture.get(10, TimeUnit.SECONDS);
            second = secondFuture.get(10, TimeUnit.SECONDS);
        } finally {
            start.countDown();
            executor.shutdownNow();
        }

        List<ExecutionOutcome> outcomes = List.of(first, second);
        assertEquals(1, outcomes.stream().filter(outcome -> outcome.job() != null).count());
        assertEquals(1, outcomes.stream().filter(outcome -> outcome.error() != null).count());

        ExecutionOutcome winner = outcomes.stream().filter(outcome -> outcome.job() != null).findFirst().orElseThrow();
        ExecutionOutcome loser = outcomes.stream().filter(outcome -> outcome.error() != null).findFirst().orElseThrow();

        assertEquals("QUEUED", winner.job().get("status"));
        assertNotNull(winner.job().get("jobId"));
        assertEquals(409, loser.error().getCode());
        assertTrue(loser.error().getMessage().contains("预检未通过")
                || loser.error().getMessage().contains("已有升级任务"));
        assertEquals(1, service.jobs().size());
        assertTrue(Files.isRegularFile(temporaryDirectory.resolve("maintenance/upgrade/active-job.lock")));
    }

    @Test
    void runningJobWithoutRunnerMarkerIsRequeuedForIdempotentRecovery() throws Exception {
        storeValidPackage();
        Map<String, Object> job = service.execute(
                PACKAGE_ID, "admin", "127.0.0.1", "production deployment", "CHG-1001");
        String jobId = String.valueOf(job.get("jobId"));
        Path jobDirectory = temporaryDirectory.resolve("maintenance/upgrade/jobs").resolve(jobId);
        Files.delete(jobDirectory.resolve(".ready"));
        objectMapper.writeValue(jobDirectory.resolve("status.json").toFile(), Map.of(
                "jobId", jobId,
                "status", "RUNNING",
                "phase", "HEALTH_CHECK",
                "progress", 88));

        service.jobs();

        assertTrue(Files.isRegularFile(jobDirectory.resolve(".ready")));
    }

    @Test
    void terminalJobReleasesDurableLockDuringRecovery() throws Exception {
        storeValidPackage();
        Map<String, Object> job = service.execute(
                PACKAGE_ID, "admin", "127.0.0.1", "production deployment", "CHG-1001");
        String jobId = String.valueOf(job.get("jobId"));
        Path upgradeRoot = temporaryDirectory.resolve("maintenance/upgrade");
        objectMapper.writeValue(upgradeRoot.resolve("jobs").resolve(jobId).resolve("status.json").toFile(), Map.of(
                "jobId", jobId,
                "status", "SUCCEEDED",
                "phase", "COMPLETED",
                "progress", 100));

        service.jobs();

        assertFalse(Files.exists(upgradeRoot.resolve("active-job.lock")));
    }

    private ExecutionOutcome executeWhenReleased(SoftwareUpgradeService target, CountDownLatch ready,
                                                   CountDownLatch start, String changeTicket) throws Exception {
        ready.countDown();
        assertTrue(start.await(5, TimeUnit.SECONDS));
        try {
            return new ExecutionOutcome(target.execute(
                    PACKAGE_ID, "admin", "127.0.0.1", "concurrent deployment", changeTicket), null);
        } catch (BusinessException error) {
            return new ExecutionOutcome(null, error);
        }
    }

    private SoftwareUpgradeService newService() {
        UpgradePackageVerifier verifier = new UpgradePackageVerifier(objectMapper, properties);
        SoftwareUpgradeService result = new SoftwareUpgradeService(
                objectMapper, verifier, properties, mock(JdbcTemplate.class));
        ReflectionTestUtils.setField(result, "dataDir", temporaryDirectory.resolve("maintenance").toString());
        return result;
    }

    private Map<String, Object> storeValidPackage() throws Exception {
        return storePackage(PACKAGE_ID, Map.of());
    }

    private Map<String, Object> storePackage(String packageId, Map<String, Object> manifestOverrides) throws Exception {
        Path packageFile = UpgradePackageFixtures.packageFile(
                objectMapper,
                temporaryDirectory,
                packageId,
                manifestOverrides,
                UpgradePackageFixtures.validWebArchive(),
                Map.of());
        MockMultipartFile multipart = new MockMultipartFile(
                "file", "release-1.1.0.zip", "application/zip", Files.readAllBytes(packageFile));
        return service.store(multipart, "admin", "127.0.0.1");
    }

    private void markTerminal(Map<String, Object> job, String status,
                              String previousRelease, String currentRelease) throws Exception {
        String jobId = String.valueOf(job.get("jobId"));
        Path upgradeRoot = temporaryDirectory.resolve("maintenance/upgrade");
        objectMapper.writeValue(upgradeRoot.resolve("jobs").resolve(jobId).resolve("status.json").toFile(), Map.of(
                "jobId", jobId,
                "status", status,
                "phase", "COMPLETED",
                "progress", 100,
                "previousRelease", previousRelease,
                "currentRelease", currentRelease));
        Files.deleteIfExists(upgradeRoot.resolve("active-job.lock"));
        if ("SUCCEEDED".equals(status)) {
            writeInstalledVersion(String.valueOf(job.get("targetVersion")), currentRelease, jobId);
        }
    }

    private void writeInstalledVersion(String version, String release, String jobId) throws Exception {
        Path upgradeRoot = temporaryDirectory.resolve("maintenance/upgrade");
        Files.createDirectories(upgradeRoot);
        objectMapper.writeValue(upgradeRoot.resolve("installed-version.json").toFile(), Map.of(
                "schemaVersion", 1,
                "version", version,
                "release", release,
                "jobId", jobId,
                "updatedAt", java.time.Instant.now().toString()));
    }

    private void writeHeartbeat(java.time.Instant at) throws Exception {
        Path upgradeRoot = temporaryDirectory.resolve("maintenance/upgrade");
        Files.createDirectories(upgradeRoot);
        objectMapper.writeValue(upgradeRoot.resolve("runner-heartbeat.json").toFile(), Map.of(
                "schemaVersion", 1,
                "runner", "sec-alert-updater",
                "at", at.toString()));
    }

    private void createDirectoryLink(Path link, Path target) throws Exception {
        try {
            Files.createSymbolicLink(link, target);
        } catch (FileSystemException linkError) {
            if (!System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("windows")) throw linkError;
            Process process = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString()).start();
            assertTrue(process.waitFor(5, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue());
        }
    }

    private void removeDirectoryLink(Path link) throws Exception {
        if (!Files.exists(link, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        if (System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("windows")) {
            Process process = new ProcessBuilder("cmd", "/c", "rmdir", link.toString()).start();
            assertTrue(process.waitFor(5, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue());
        } else {
            Files.delete(link);
        }
    }

    private void assertPackageDeletionBlocked() {
        BusinessException error = assertThrows(BusinessException.class,
                () -> service.deletePackage(PACKAGE_ID, "admin", "127.0.0.1"));
        assertEquals(409, error.getCode());
        assertTrue(Files.isRegularFile(temporaryDirectory.resolve(
                "maintenance/upgrade/packages/" + PACKAGE_ID + ".zip")));
        assertTrue(Files.isRegularFile(temporaryDirectory.resolve(
                "maintenance/upgrade/packages/" + PACKAGE_ID + ".json")));
    }

    private String sha256(Path file) throws Exception {
        return java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }

    private void assertRunnerUnavailable() {
        Map<String, Object> preflight = service.preflight(PACKAGE_ID);
        assertEquals(Boolean.FALSE, service.capabilities().get("runnerReady"));
        assertEquals("FAIL", checksByCode(preflight).get("UPGRADE_AGENT").get("status"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Map<String, Object>> checksByCode(Map<String, Object> preflight) {
        List<Map<String, Object>> checks = (List<Map<String, Object>>) preflight.get("checks");
        return checks.stream().collect(java.util.stream.Collectors.toMap(
                item -> String.valueOf(item.get("code")), item -> item));
    }

    private record ExecutionOutcome(Map<String, Object> job, BusinessException error) {
    }
}
