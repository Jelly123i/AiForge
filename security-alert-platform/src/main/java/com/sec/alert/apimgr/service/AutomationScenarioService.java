package com.sec.alert.apimgr.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sec.alert.apimgr.entity.AutomationRunEntity;
import com.sec.alert.apimgr.entity.AutomationScenarioEntity;
import com.sec.alert.apimgr.mapper.AutomationScenarioMapper;
import com.sec.alert.core.common.BusinessException;
import com.sec.alert.core.common.PageResult;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Service
@RequiredArgsConstructor
public class AutomationScenarioService extends ServiceImpl<AutomationScenarioMapper, AutomationScenarioEntity> {
    private final AutomationRunService runService;
    private final AutomationScenarioRunner runner;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbcTemplate;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @PostConstruct
    public void ensureSchema() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS sec_api_test_scenario (
                    id BIGINT PRIMARY KEY,
                    scenario_name VARCHAR(150) NOT NULL,
                    description VARCHAR(1000),
                    application_id BIGINT,
                    environment_id BIGINT,
                    steps_json LONGTEXT NOT NULL,
                    status TINYINT NOT NULL DEFAULT 1,
                    last_run_status VARCHAR(20),
                    last_run_time DATETIME,
                    create_time DATETIME NOT NULL,
                    update_time DATETIME NOT NULL,
                    deleted TINYINT NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS sec_api_test_run (
                    id BIGINT PRIMARY KEY,
                    scenario_id BIGINT NOT NULL,
                    scenario_name VARCHAR(150) NOT NULL,
                    run_status VARCHAR(20) NOT NULL,
                    progress INT NOT NULL DEFAULT 0,
                    current_step INT NOT NULL DEFAULT 0,
                    total_steps INT NOT NULL DEFAULT 0,
                    passed_steps INT NOT NULL DEFAULT 0,
                    failed_steps INT NOT NULL DEFAULT 0,
                    duration_ms BIGINT NOT NULL DEFAULT 0,
                    report_json LONGTEXT,
                    operator VARCHAR(100),
                    start_time DATETIME NOT NULL,
                    end_time DATETIME,
                    create_time DATETIME NOT NULL,
                    update_time DATETIME NOT NULL,
                    deleted TINYINT NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.update("""
                UPDATE sec_api_test_run
                   SET run_status='ABORTED', end_time=CURRENT_TIMESTAMP, update_time=CURRENT_TIMESTAMP
                 WHERE run_status='RUNNING'
                """);
    }

    public PageResult<AutomationScenarioEntity> pageScenarios(long pageNum, long pageSize, String keyword) {
        LambdaQueryWrapper<AutomationScenarioEntity> query = new LambdaQueryWrapper<AutomationScenarioEntity>()
                .and(StringUtils.hasText(keyword), wrapper -> wrapper
                        .like(AutomationScenarioEntity::getScenarioName, keyword)
                        .or().like(AutomationScenarioEntity::getDescription, keyword))
                .orderByDesc(AutomationScenarioEntity::getUpdateTime);
        Page<AutomationScenarioEntity> page = page(new Page<>(pageNum, pageSize), query);
        page.getRecords().forEach(this::enrich);
        return new PageResult<>(page.getTotal(), page.getRecords(), pageNum, pageSize);
    }

    public AutomationScenarioEntity detail(Long id) {
        AutomationScenarioEntity entity = requireScenario(id);
        enrich(entity);
        return entity;
    }

    @Transactional
    public Long createScenario(AutomationScenarioEntity entity) {
        validate(entity);
        if (entity.getStatus() == null) entity.setStatus(1);
        save(entity);
        return entity.getId();
    }

    @Transactional
    public void updateScenario(Long id, AutomationScenarioEntity entity) {
        requireScenario(id);
        entity.setId(id);
        validate(entity);
        updateById(entity);
    }

    @Transactional
    public void deleteScenario(Long id) {
        requireScenario(id);
        removeById(id);
    }

    public Long startRun(Long scenarioId, String operator) {
        AutomationScenarioEntity scenario = requireScenario(scenarioId);
        if (!Integer.valueOf(1).equals(scenario.getStatus())) {
            throw new BusinessException(400, "测试场景已停用");
        }
        int totalSteps = enabledStepCount(scenario.getStepsJson());
        if (totalSteps == 0) throw new BusinessException(400, "测试场景没有可执行步骤");

        AutomationRunEntity run = new AutomationRunEntity();
        run.setScenarioId(scenario.getId());
        run.setScenarioName(scenario.getScenarioName());
        run.setRunStatus("RUNNING");
        run.setProgress(0);
        run.setCurrentStep(0);
        run.setTotalSteps(totalSteps);
        run.setPassedSteps(0);
        run.setFailedSteps(0);
        run.setDurationMs(0L);
        run.setReportJson(writeJson(Map.of("stepResults", List.of())));
        run.setOperator(StringUtils.hasText(operator) ? operator : "system");
        run.setStartTime(LocalDateTime.now());
        runService.save(run);

        executor.submit(() -> executeRun(run.getId(), scenario, run.getOperator()));
        return run.getId();
    }

    public AutomationRunEntity runDetail(Long id) {
        AutomationRunEntity run = runService.getById(id);
        if (run == null) throw new BusinessException(404, "测试运行记录不存在");
        return run;
    }

    public PageResult<AutomationRunEntity> pageRuns(long pageNum, long pageSize, Long scenarioId) {
        return runService.pageRuns(pageNum, pageSize, scenarioId);
    }

    public Map<String, Object> statistics() {
        LocalDateTime today = LocalDate.now().atStartOfDay();
        List<AutomationRunEntity> todayRuns = runService.lambdaQuery()
                .ge(AutomationRunEntity::getStartTime, today)
                .list();
        long finished = todayRuns.stream()
                .filter(run -> List.of("PASSED", "FAILED").contains(run.getRunStatus()))
                .count();
        long passed = todayRuns.stream().filter(run -> "PASSED".equals(run.getRunStatus())).count();
        long failedSteps = todayRuns.stream().mapToLong(run -> run.getFailedSteps() == null ? 0 : run.getFailedSteps()).sum();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scenarioCount", count());
        result.put("todayRuns", todayRuns.size());
        result.put("passRate", finished == 0 ? 0 : Math.round(passed * 100.0 / finished));
        result.put("failedSteps", failedSteps);
        result.put("running", todayRuns.stream().filter(run -> "RUNNING".equals(run.getRunStatus())).count());
        return result;
    }

    private void executeRun(Long runId, AutomationScenarioEntity scenario, String operator) {
        long started = System.nanoTime();
        try {
            AutomationScenarioRunner.RunReport report = runner.run(scenario, operator,
                    snapshot -> updateProgress(runId, snapshot));
            AutomationRunEntity update = new AutomationRunEntity();
            update.setId(runId);
            update.setRunStatus(report.status());
            update.setProgress(100);
            update.setCurrentStep(report.stepResults().size());
            update.setTotalSteps(report.totalSteps());
            update.setPassedSteps(report.passedSteps());
            update.setFailedSteps(report.failedSteps());
            update.setDurationMs(report.durationMs());
            update.setReportJson(writeJson(report));
            update.setEndTime(LocalDateTime.now());
            runService.updateById(update);
            updateScenarioResult(scenario.getId(), report.status());
        } catch (Exception exception) {
            AutomationRunEntity update = new AutomationRunEntity();
            update.setId(runId);
            update.setRunStatus("FAILED");
            update.setProgress(100);
            update.setFailedSteps(1);
            update.setDurationMs((System.nanoTime() - started) / 1_000_000);
            update.setReportJson(writeJson(Map.of(
                    "error", rootMessage(exception),
                    "stepResults", List.of()
            )));
            update.setEndTime(LocalDateTime.now());
            runService.updateById(update);
            updateScenarioResult(scenario.getId(), "FAILED");
        }
    }

    private void updateProgress(Long runId, AutomationScenarioRunner.RunSnapshot snapshot) {
        AutomationRunEntity update = new AutomationRunEntity();
        update.setId(runId);
        update.setProgress(snapshot.progress());
        update.setCurrentStep(snapshot.currentStep());
        update.setTotalSteps(snapshot.totalSteps());
        update.setPassedSteps(snapshot.passedSteps());
        update.setFailedSteps(snapshot.failedSteps());
        update.setReportJson(writeJson(Map.of("stepResults", snapshot.stepResults())));
        runService.updateById(update);
    }

    private void updateScenarioResult(Long scenarioId, String status) {
        AutomationScenarioEntity update = new AutomationScenarioEntity();
        update.setId(scenarioId);
        update.setLastRunStatus(status);
        update.setLastRunTime(LocalDateTime.now());
        updateById(update);
    }

    private void validate(AutomationScenarioEntity entity) {
        if (!StringUtils.hasText(entity.getScenarioName())) {
            throw new BusinessException(400, "场景名称不能为空");
        }
        if (entity.getScenarioName().length() > 150) {
            entity.setScenarioName(entity.getScenarioName().substring(0, 150));
        }
        int stepCount = enabledStepCount(entity.getStepsJson());
        if (stepCount == 0) throw new BusinessException(400, "至少添加一个启用的接口步骤");
        if (stepCount > 200) throw new BusinessException(400, "单个场景最多包含 200 个启用步骤");
        if (entity.getApplicationId() != null) {
            Long count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM sec_resource_application WHERE id=? AND deleted=0",
                    Long.class, entity.getApplicationId());
            if (count == null || count == 0) throw new BusinessException(400, "所选应用不存在");
        }
    }

    private int enabledStepCount(String stepsJson) {
        if (!StringUtils.hasText(stepsJson)) return 0;
        try {
            List<Map<String, Object>> steps = objectMapper.readValue(stepsJson, new TypeReference<>() {});
            for (Map<String, Object> step : steps) {
                if (step.get("apiId") == null) throw new BusinessException(400, "测试步骤缺少 API");
            }
            return (int) steps.stream().filter(step -> !Boolean.FALSE.equals(step.get("enabled"))).count();
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new BusinessException(400, "测试步骤配置格式不正确");
        }
    }

    private void enrich(AutomationScenarioEntity entity) {
        entity.setStepCount(enabledStepCount(entity.getStepsJson()));
        if (entity.getApplicationId() == null) return;
        try {
            entity.setApplicationName(jdbcTemplate.queryForObject(
                    "SELECT app_name FROM sec_resource_application WHERE id=? AND deleted=0",
                    String.class, entity.getApplicationId()));
        } catch (Exception ignored) {
            entity.setApplicationName("应用已删除");
        }
    }

    private AutomationScenarioEntity requireScenario(Long id) {
        AutomationScenarioEntity entity = getById(id);
        if (entity == null) throw new BusinessException(404, "测试场景不存在");
        return entity;
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception exception) {
            return "{}";
        }
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) current = current.getCause();
        return current.getMessage() == null ? "自动化测试执行失败" : current.getMessage();
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}
