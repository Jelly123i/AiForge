package com.sec.alert.apimgr.controller;

import com.sec.alert.apimgr.entity.ApiCallLogEntity;
import com.sec.alert.apimgr.service.ApiCallLogService;
import com.sec.alert.core.common.PageResult;
import com.sec.alert.core.common.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/apimgr/log")
@RequiredArgsConstructor
public class ApiCallLogController {
    private final ApiCallLogService logService;

    @GetMapping("/list")
    public Result<PageResult<ApiCallLogEntity>> list(@RequestParam(defaultValue = "1") long pageNum,
                                                     @RequestParam(defaultValue = "20") long pageSize,
                                                     @RequestParam(required = false) Long apiId) {
        return Result.success(logService.pageLogs(pageNum, pageSize, apiId));
    }
}
