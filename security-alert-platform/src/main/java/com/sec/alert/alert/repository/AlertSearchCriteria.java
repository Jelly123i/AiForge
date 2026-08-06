package com.sec.alert.alert.repository;

import lombok.Data;
import java.time.LocalDateTime;

@Data
public class AlertSearchCriteria {
    private LocalDateTime startTime;
    private LocalDateTime endTime;
    private String level;
    private String vendor;
    private String productType;
    private String srcIp;
    private String dstIp;
    private String keyword;
    private long pageNum = 1;
    private long pageSize = 20;
}
