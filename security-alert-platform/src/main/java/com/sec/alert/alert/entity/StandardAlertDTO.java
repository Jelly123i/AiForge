package com.sec.alert.alert.entity;

import lombok.Data;
import java.time.LocalDateTime;

@Data
public class StandardAlertDTO {
    private String alertId;
    private LocalDateTime alertTime;
    private String level;
    private String levelName;
    private String alertType;
    private String alertName;
    private String description;
    private String vendor;
    private String productType;
    private String deviceName;
    private String deviceIp;
    private String srcIp;
    private Integer srcPort;
    private String dstIp;
    private Integer dstPort;
    private String protocol;
    private String rawData;
    private Integer status;
    private LocalDateTime createTime;
}
