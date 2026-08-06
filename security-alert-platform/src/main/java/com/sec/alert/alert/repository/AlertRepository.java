package com.sec.alert.alert.repository;

import com.sec.alert.alert.entity.StandardAlertDTO;
import com.sec.alert.core.common.PageResult;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface AlertRepository {
    void saveAll(List<StandardAlertDTO> alerts);
    Optional<StandardAlertDTO> findById(String alertId);
    boolean exists(String alertId);
    PageResult<StandardAlertDTO> search(AlertSearchCriteria criteria);
    List<StandardAlertDTO> findAll(LocalDateTime start, LocalDateTime end);
    long deleteBefore(LocalDateTime cutoff);
    void replaceAll(List<StandardAlertDTO> alerts);
}
