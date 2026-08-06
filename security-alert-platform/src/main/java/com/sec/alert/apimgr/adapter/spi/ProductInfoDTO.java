package com.sec.alert.apimgr.adapter.spi;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class ProductInfoDTO {
    private String vendor;
    private String productType;
    private String version;
    private String description;
}
