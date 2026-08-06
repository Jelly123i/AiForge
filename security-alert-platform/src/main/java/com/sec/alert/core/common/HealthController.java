package com.sec.alert.core.common;

import com.sec.alert.admin.upgrade.SoftwareUpgradeService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/health")
@RequiredArgsConstructor
public class HealthController {
    private final JdbcTemplate jdbcTemplate;
    private final SoftwareUpgradeService upgradeService;

    @GetMapping
    public ResponseEntity<Result<Map<String, Object>>> health() {
        boolean databaseReady;
        try {
            Integer value = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            databaseReady = value != null && value == 1;
        } catch (Exception ignored) {
            databaseReady = false;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("status", databaseReady ? "UP" : "DOWN");
        data.put("readiness", databaseReady ? "READY" : "NOT_READY");
        data.put("database", databaseReady ? "UP" : "DOWN");
        data.put("productVersion", upgradeService.currentVersion());
        data.put("checkedAt", Instant.now().toString());
        HttpStatus status = databaseReady ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE;
        return ResponseEntity.status(status).body(Result.success(data));
    }
}
