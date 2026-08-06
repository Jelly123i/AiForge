package com.sec.alert.apimgr.controller;

import com.sec.alert.apimgr.entity.ApiInterfaceEntity;
import com.sec.alert.apimgr.entity.ApiDocumentParseResult;
import com.sec.alert.apimgr.service.ApiDocumentParseService;
import com.sec.alert.apimgr.service.AiDocumentParseProgressService;
import com.sec.alert.apimgr.service.ApiExecutionService;
import com.sec.alert.apimgr.service.ApiInterfaceService;
import com.sec.alert.core.common.BusinessException;
import com.sec.alert.core.common.PageResult;
import com.sec.alert.core.common.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/apimgr/interface")
@RequiredArgsConstructor
public class ApiInterfaceController {
    private final ApiInterfaceService interfaceService;
    private final ApiExecutionService executionService;
    private final ApiDocumentParseService documentParseService;
    private final AiDocumentParseProgressService documentParseProgressService;

    @GetMapping
    public Result<PageResult<ApiInterfaceEntity>> list(@RequestParam(defaultValue = "1") long pageNum,
                                                       @RequestParam(defaultValue = "20") long pageSize,
                                                       @RequestParam(required = false) String keyword,
                                                       @RequestParam(required = false) String productType,
                                                       @RequestParam(required = false) String vendor,
                                                       @RequestParam(required = false) Long applicationId) {
        return Result.success(interfaceService.pageInterfaces(pageNum, pageSize, keyword, productType, vendor, applicationId));
    }

    @GetMapping("/{id}")
    public Result<ApiInterfaceEntity> detail(@PathVariable Long id) {
        ApiInterfaceEntity entity = interfaceService.getById(id);
        if (entity != null && entity.getAuthConfig() != null) entity.setAuthConfig("******");
        return Result.success(entity);
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Long> create(@RequestBody ApiInterfaceEntity entity) {
        return Result.success(interfaceService.create(entity));
    }

    @PostMapping("/import")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Integer> importInterfaces(@RequestBody List<ApiInterfaceEntity> entities) {
        return Result.success(interfaceService.importInterfaces(entities));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> update(@PathVariable Long id, @RequestBody ApiInterfaceEntity entity) {
        interfaceService.update(id, entity);
        return Result.success();
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> delete(@PathVariable Long id) {
        interfaceService.deletePermanently(id);
        return Result.success();
    }

    @PutMapping("/{id}/status")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> status(@PathVariable Long id, @RequestBody Map<String, Integer> request) {
        ApiInterfaceEntity entity = new ApiInterfaceEntity();
        entity.setId(id);
        entity.setStatus(request.get("status"));
        interfaceService.updateById(entity);
        return Result.success();
    }

    @PostMapping("/test/{id}")
    public Result<Boolean> test(@PathVariable Long id) {
        return Result.success(executionService.test(id));
    }

    @PostMapping("/call/{id}")
    public Result<Map<String, Object>> call(@PathVariable Long id,
                                            @RequestBody(required = false) Map<String, Object> params) {
        return Result.success(executionService.call(id, params == null ? Map.of() : params));
    }

    @PostMapping(value = "/document/parse", consumes = "multipart/form-data")
    public Result<ApiDocumentParseResult> parseDocument(
            @RequestPart("file") MultipartFile file,
            @RequestParam(required = false) String vendor,
            @RequestParam(required = false) String productType,
            @RequestParam(required = false) String baseUrl,
            @RequestParam(required = false) String jobId) {
        return Result.success(documentParseService.parse(file, vendor, productType, baseUrl, jobId));
    }

    @GetMapping("/document/progress/{jobId}")
    public Result<Map<String, Object>> parseProgress(@PathVariable String jobId) {
        return Result.success(documentParseProgressService.get(jobId));
    }
}
