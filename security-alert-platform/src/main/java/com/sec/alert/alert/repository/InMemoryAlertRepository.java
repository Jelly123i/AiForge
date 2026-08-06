package com.sec.alert.alert.repository;

import com.sec.alert.alert.entity.StandardAlertDTO;
import com.sec.alert.core.common.PageResult;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Repository
@ConditionalOnProperty(name = "platform.opensearch.enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryAlertRepository implements AlertRepository {
    private final ConcurrentHashMap<String, StandardAlertDTO> alerts = new ConcurrentHashMap<>();

    @Override
    public void saveAll(List<StandardAlertDTO> values) {
        values.forEach(value -> alerts.putIfAbsent(value.getAlertId(), value));
    }

    @Override
    public Optional<StandardAlertDTO> findById(String alertId) {
        return Optional.ofNullable(alerts.get(alertId));
    }

    @Override
    public boolean exists(String alertId) {
        return alerts.containsKey(alertId);
    }

    @Override
    public PageResult<StandardAlertDTO> search(AlertSearchCriteria c) {
        List<StandardAlertDTO> filtered = alerts.values().stream()
                .filter(a -> c.getStartTime() == null || !a.getAlertTime().isBefore(c.getStartTime()))
                .filter(a -> c.getEndTime() == null || !a.getAlertTime().isAfter(c.getEndTime()))
                .filter(a -> !StringUtils.hasText(c.getLevel()) || c.getLevel().equals(a.getLevel()))
                .filter(a -> !StringUtils.hasText(c.getVendor()) || c.getVendor().equals(a.getVendor()))
                .filter(a -> !StringUtils.hasText(c.getProductType()) || c.getProductType().equals(a.getProductType()))
                .filter(a -> !StringUtils.hasText(c.getSrcIp()) || c.getSrcIp().equals(a.getSrcIp()))
                .filter(a -> !StringUtils.hasText(c.getDstIp()) || c.getDstIp().equals(a.getDstIp()))
                .filter(a -> matchesKeyword(a, c.getKeyword()))
                .sorted(Comparator.comparing(StandardAlertDTO::getAlertTime).reversed())
                .toList();
        int from = (int) Math.min(filtered.size(), Math.max(0, (c.getPageNum() - 1) * c.getPageSize()));
        int to = (int) Math.min(filtered.size(), from + c.getPageSize());
        return new PageResult<>(filtered.size(), filtered.subList(from, to), c.getPageNum(), c.getPageSize());
    }

    @Override
    public List<StandardAlertDTO> findAll(LocalDateTime start, LocalDateTime end) {
        AlertSearchCriteria criteria = new AlertSearchCriteria();
        criteria.setStartTime(start);
        criteria.setEndTime(end);
        criteria.setPageSize(Integer.MAX_VALUE);
        return search(criteria).getList();
    }

    @Override
    public long deleteBefore(LocalDateTime cutoff) {
        long before = alerts.size();
        alerts.entrySet().removeIf(entry -> entry.getValue().getAlertTime() != null
                && entry.getValue().getAlertTime().isBefore(cutoff));
        return before - alerts.size();
    }

    @Override
    public void replaceAll(List<StandardAlertDTO> values) {
        alerts.clear();
        saveAll(values);
    }

    private boolean matchesKeyword(StandardAlertDTO alert, String keyword) {
        if (!StringUtils.hasText(keyword)) return true;
        String lower = keyword.toLowerCase();
        return contains(alert.getAlertName(), lower) || contains(alert.getDescription(), lower)
                || contains(alert.getAlertType(), lower);
    }

    private boolean contains(String value, String lowerKeyword) {
        return value != null && value.toLowerCase().contains(lowerKeyword);
    }
}
