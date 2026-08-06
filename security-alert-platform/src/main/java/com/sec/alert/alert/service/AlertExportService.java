package com.sec.alert.alert.service;

import com.sec.alert.alert.entity.StandardAlertDTO;
import com.sec.alert.alert.repository.AlertRepository;
import com.sec.alert.alert.repository.AlertSearchCriteria;
import com.sec.alert.core.common.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

@Slf4j
@Service
@RequiredArgsConstructor
public class AlertExportService {
    private final AlertRepository repository;
    @Qualifier("virtualThreadExecutor")
    private final ExecutorService executor;
    private final Map<String, ExportJob> jobs = new ConcurrentHashMap<>();

    @Value("${platform.export-directory:./data/exports}")
    private String exportDirectory;

    public String create(AlertSearchCriteria criteria) {
        String id = UUID.randomUUID().toString();
        jobs.put(id, new ExportJob(id, "PROCESSING", null, null));
        executor.submit(() -> execute(id, criteria));
        return id;
    }

    public ExportJob status(String id) {
        ExportJob job = jobs.get(id);
        if (job == null) throw new BusinessException(404, "导出任务不存在");
        return job;
    }

    public Path file(String id) {
        ExportJob job = status(id);
        if (!"COMPLETED".equals(job.status()) || job.file() == null) {
            throw new BusinessException(400, "导出文件尚未生成");
        }
        return job.file();
    }

    private void execute(String id, AlertSearchCriteria criteria) {
        Path output = null;
        try {
            Path directory = Path.of(exportDirectory).toAbsolutePath().normalize();
            Files.createDirectories(directory);
            output = directory.resolve("alerts-" + id + ".xlsx");
            criteria.setPageNum(1);
            criteria.setPageSize(100_000);
            List<StandardAlertDTO> alerts = repository.search(criteria).getList();
            try (SXSSFWorkbook workbook = new SXSSFWorkbook(200);
                 OutputStream stream = Files.newOutputStream(output)) {
                var sheet = workbook.createSheet("安全告警");
                String[] headers = {"告警时间", "级别", "告警名称", "告警类型", "厂商", "产品类型",
                        "设备IP", "源IP", "源端口", "目的IP", "目的端口", "协议", "状态", "描述"};
                var header = sheet.createRow(0);
                for (int i = 0; i < headers.length; i++) header.createCell(i).setCellValue(headers[i]);
                int rowIndex = 1;
                for (StandardAlertDTO alert : alerts) {
                    var row = sheet.createRow(rowIndex++);
                    Object[] values = {alert.getAlertTime(), alert.getLevelName(), alert.getAlertName(),
                            alert.getAlertType(), alert.getVendor(), alert.getProductType(), alert.getDeviceIp(),
                            alert.getSrcIp(), alert.getSrcPort(), alert.getDstIp(), alert.getDstPort(),
                            alert.getProtocol(), alert.getStatus(), alert.getDescription()};
                    for (int i = 0; i < values.length; i++) {
                        row.createCell(i).setCellValue(values[i] == null ? "" : String.valueOf(values[i]));
                    }
                }
                workbook.write(stream);
                workbook.dispose();
            }
            jobs.put(id, new ExportJob(id, "COMPLETED", output, null));
            log.info("告警导出任务完成, jobId={}, file={}", id, output);
        } catch (Exception e) {
            jobs.put(id, new ExportJob(id, "FAILED", output, e.getMessage()));
            log.error("告警导出任务失败, jobId={}", id, e);
        }
    }

    public record ExportJob(String id, String status, Path file, String error) {
        public String getDownloadUrl() {
            return "COMPLETED".equals(status) ? "/api/v1/alert/export/" + id + "/download" : null;
        }
    }
}
