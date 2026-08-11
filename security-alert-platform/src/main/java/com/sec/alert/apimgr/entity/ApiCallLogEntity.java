package com.sec.alert.apimgr.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.sec.alert.core.common.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sec_api_call_log")
public class ApiCallLogEntity extends BaseEntity {
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long apiId;
    private String callType;
    private String requestParam;
    private String traceJson;
    private Integer responseStatus;
    private Integer costTime;
    private String errorMsg;
    private String operator;
    private LocalDateTime callTime;
}
