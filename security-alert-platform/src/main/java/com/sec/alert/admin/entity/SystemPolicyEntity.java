package com.sec.alert.admin.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("sec_system_policy")
public class SystemPolicyEntity {
    @TableId(type = IdType.INPUT)
    private Long id;
    private Integer passwordLength;
    private Integer loginAttempts;
    private Integer sessionTimeout;
    private Boolean strongPassword;
    private Boolean auditEnabled;
}
