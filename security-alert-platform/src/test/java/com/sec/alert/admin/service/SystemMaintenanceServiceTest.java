package com.sec.alert.admin.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sec.alert.alert.repository.AlertRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

class SystemMaintenanceServiceTest {

    @Test
    void pingReturnsOutputWhenFixedCommandSucceeds() {
        FakeDiagnosticService service = new FakeDiagnosticService(
                new SystemMaintenanceService.DiagnosticCommandResult(
                        SystemMaintenanceService.DiagnosticCommandStatus.SUCCEEDED, "4 packets received"));

        Map<String, Object> result = service.diagnose("ping", "127.0.0.1", null);

        assertEquals(Boolean.TRUE, result.get("success"));
        assertEquals("4 packets received", result.get("output"));
        assertEquals(List.of(List.of("/usr/bin/ping", "-c", "4", "-W", "2", "127.0.0.1")), service.commands());
        assertEquals(List.of(12L), service.timeouts());
    }

    @Test
    void pingNonZeroExitReturnsReadableFailureWithoutCommandOutput() {
        FakeDiagnosticService service = new FakeDiagnosticService(
                new SystemMaintenanceService.DiagnosticCommandResult(
                        SystemMaintenanceService.DiagnosticCommandStatus.FAILED,
                        "java.lang.IllegalStateException: secret=do-not-log"));

        Map<String, Object> result = service.diagnose("ping", "127.0.0.1", null);

        assertEquals(Boolean.FALSE, result.get("success"));
        assertEquals("Ping 探测失败", result.get("output"));
        assertFalse(String.valueOf(result.get("output")).contains("secret"));
    }

    @Test
    void pingTimeoutReturnsReadableFailure() {
        FakeDiagnosticService service = new FakeDiagnosticService(
                new SystemMaintenanceService.DiagnosticCommandResult(
                        SystemMaintenanceService.DiagnosticCommandStatus.TIMED_OUT, ""));

        Map<String, Object> result = service.diagnose("ping", "127.0.0.1", null);

        assertEquals(Boolean.FALSE, result.get("success"));
        assertEquals("Ping 探测超时", result.get("output"));
    }

    @Test
    void missingPingCommandReturnsReadableFailure() {
        FakeDiagnosticService service = new FakeDiagnosticService(
                new SystemMaintenanceService.DiagnosticCommandResult(
                        SystemMaintenanceService.DiagnosticCommandStatus.UNAVAILABLE, ""));

        Map<String, Object> result = service.diagnose("ping", "127.0.0.1", null);

        assertEquals(Boolean.FALSE, result.get("success"));
        assertEquals("服务器未安装 ping 工具或无法执行", result.get("output"));
    }

    @Test
    void tracerouteUsesResolvedNumericAddressAndMasksFailureOutput() {
        FakeDiagnosticService service = new FakeDiagnosticService(
                new SystemMaintenanceService.DiagnosticCommandResult(
                        SystemMaintenanceService.DiagnosticCommandStatus.FAILED,
                        "java.lang.IllegalStateException: secret=do-not-log"));

        try (var files = mockStatic(Files.class)) {
            files.when(() -> Files.isExecutable(Path.of("/usr/bin/tracepath"))).thenReturn(true);

            Map<String, Object> result = service.diagnose("traceroute", "localhost", null);

            assertEquals(Boolean.FALSE, result.get("success"));
            assertEquals("路由跟踪失败", result.get("output"));
            assertFalse(String.valueOf(result.get("output")).contains("secret"));
        }
        assertEquals(List.of(List.of("/usr/bin/tracepath", "-m", "12", "127.0.0.1")), service.commands());
        assertEquals(List.of(12L), service.timeouts());
    }

    private static final class FakeDiagnosticService extends SystemMaintenanceService {
        private final Deque<SystemMaintenanceService.DiagnosticCommandResult> results;
        private final List<List<String>> commands = new ArrayList<>();
        private final List<Long> timeouts = new ArrayList<>();

        private FakeDiagnosticService(SystemMaintenanceService.DiagnosticCommandResult... results) {
            super(new ObjectMapper(), mock(AlertRepository.class), mock(JdbcTemplate.class));
            this.results = new ArrayDeque<>(List.of(results));
        }

        @Override
        protected SystemMaintenanceService.DiagnosticCommandResult runDiagnosticCommand(
                List<String> command, long timeoutSeconds) {
            commands.add(List.copyOf(command));
            timeouts.add(timeoutSeconds);
            assertFalse(results.isEmpty(), "unexpected diagnostic command");
            return results.removeFirst();
        }

        private List<List<String>> commands() {
            return commands;
        }

        private List<Long> timeouts() {
            return timeouts;
        }
    }
}
