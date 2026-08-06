package com.sec.alert.apimgr.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.sec.alert.core.common.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sec_api_interface")
public class ApiInterfaceEntity extends BaseEntity {
    @TableId(type = IdType.ASSIGN_ID)
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long applicationId;
    @TableField(exist = false)
    private String applicationName;
    private String apiName;
    private String apiCode;
    private String productType;
    private String vendor;
    private String requestMethod;
    private String requestUrl;
    private String authType;
    private String authConfig;
    private String requestParams;
    private String responseMapping;
    private Integer rateLimit;
    private Integer timeout;
    private Integer status;
}
