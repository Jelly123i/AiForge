package com.sec.alert.alert.controller;

import com.sec.alert.alert.entity.StandardAlertDTO;
import com.sec.alert.alert.repository.AlertSearchCriteria;
import com.sec.alert.alert.service.AlertCollectionService;
import com.sec.alert.alert.service.AlertExportService;
import com.sec.alert.alert.service.AlertQueryService;
import com.sec.alert.core.common.PageResult;
import com.sec.alert.core.common.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import java.time.LocalDateTime;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/alert")
@RequiredArgsConstructor
public class AlertController {
    private final AlertQueryService queryService;
    private final AlertCollectionService collectionService;
    private final AlertExportService exportService;

    @GetMapping("/list")
    public Result<PageResult<StandardAlertDTO>> list(
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime startTime,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime endTime,
            @RequestParam(required = false) String level,
            @RequestParam(required = false) String vendor,
            @RequestParam(required = false) String productType,
            @RequestParam(required = false) String srcIp,
            @RequestParam(required = false) String dstIp,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "20") long pageSize) {
        AlertSearchCriteria criteria = new AlertSearchCriteria();
        criteria.setStartTime(startTime);
        criteria.setEndTime(endTime);
        criteria.setLevel(level);
        criteria.setVendor(vendor);
        criteria.setProductType(productType);
        criteria.setSrcIp(srcIp);
        criteria.setDstIp(dstIp);
        criteria.setKeyword(keyword);
        criteria.setPageNum(pageNum);
        criteria.setPageSize(Math.min(pageSize, 200));
        return Result.success(queryService.search(criteria));
    }

    @GetMapping("/{id}")
    public Result<StandardAlertDTO> detail(@PathVariable String id) {
        return Result.success(queryService.detail(id));
    }

    @PostMapping("/collect/{apiId}")
    public Result<Map<String, Integer>> collect(@PathVariable Long apiId,
                                                @RequestBody(required = false) Map<String, Object> params) {
        int count = collectionService.collect(apiId, params == null ? Map.of() : params);
        return Result.success(Map.of("collected", count));
    }

    @GetMapping("/dashboard/summary")
    public Result<Map<String, Object>> dashboard() {
        return Result.success(queryService.dashboard());
    }

    @PostMapping("/export")
    public Result<Map<String, String>> export(@RequestBody(required = false) AlertSearchCriteria criteria) {
        String jobId = exportService.create(criteria == null ? new AlertSearchCriteria() : criteria);
        return Result.success(Map.of("jobId", jobId));
    }

    @GetMapping("/export/{jobId}")
    public Result<AlertExportService.ExportJob> exportStatus(@PathVariable String jobId) {
        return Result.success(exportService.status(jobId));
    }

    @GetMapping("/export/{jobId}/download")
    public ResponseEntity<FileSystemResource> download(@PathVariable String jobId) {
        var file = exportService.file(jobId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + file.getFileName() + "\"")
                .body(new FileSystemResource(file));
    }
}
