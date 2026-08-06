package com.sec.alert.apimgr.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.sec.alert.core.common.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sec_api_test_run")
public class AutomationRunEntity extends BaseEntity {
    @TableId(type = IdType.ASSIGN_ID)
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long scenarioId;
    private String scenarioName;
    private String runStatus;
    private Integer progress;
    private Integer currentStep;
    private Integer totalSteps;
    private Integer passedSteps;
    private Integer failedSteps;
    private Long durationMs;
    private String reportJson;
    private String operator;
    private LocalDateTime startTime;
    private LocalDateTime endTime;
}
