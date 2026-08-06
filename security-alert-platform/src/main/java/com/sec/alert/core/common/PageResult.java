package com.sec.alert.core.common;

import lombok.AllArgsConstructor;
import lombok.Data;
import java.util.List;

@Data
@AllArgsConstructor
public class PageResult<T> {
    private long total;
    private List<T> list;
    private long pageNum;
    private long pageSize;
}
