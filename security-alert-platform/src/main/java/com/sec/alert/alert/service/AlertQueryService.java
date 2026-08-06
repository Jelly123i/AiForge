package com.sec.alert.alert.service;

import com.sec.alert.alert.entity.StandardAlertDTO;
import com.sec.alert.alert.repository.AlertRepository;
import com.sec.alert.alert.repository.AlertSearchCriteria;
import com.sec.alert.core.common.BusinessException;
import com.sec.alert.core.common.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AlertQueryService {
    private final AlertRepository repository;

    public PageResult<StandardAlertDTO> search(AlertSearchCriteria criteria) {
        return repository.search(criteria);
    }

    public StandardAlertDTO detail(String id) {
        return repository.findById(id).orElseThrow(() -> new BusinessException(404, "告警不存在"));
    }

    public Map<String, Object> dashboard() {
        LocalDate today = LocalDate.now();
        LocalDateTime start = today.minusDays(6).atStartOfDay();
        List<StandardAlertDTO> all = repository.findAll(start, LocalDateTime.now());
        List<StandardAlertDTO> todayAlerts = all.stream()
                .filter(a -> !a.getAlertTime().isBefore(today.atStartOfDay())).toList();

        Map<String, Long> levelDistribution = countBy(all, StandardAlertDTO::getLevel);
        Map<String, Long> vendorTop5 = top5(countBy(all, StandardAlertDTO::getVendor));
        Map<String, Long> typeTop5 = top5(countBy(all, StandardAlertDTO::getAlertType));
        Map<String, Long> trend = new LinkedHashMap<>();
        for (int offset = 6; offset >= 0; offset--) {
            LocalDate day = today.minusDays(offset);
            long count = all.stream().filter(a -> a.getAlertTime().toLocalDate().equals(day)).count();
            trend.put(day.toString(), count);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("todayTotal", todayAlerts.size());
        summary.put("highRisk", todayAlerts.stream()
                .filter(a -> "HIGH".equals(a.getLevel()) || "CRITICAL".equals(a.getLevel())).count());
        summary.put("unhandled", todayAlerts.stream().filter(a -> a.getStatus() == null || a.getStatus() == 0).count());
        summary.put("deviceCount", all.stream().map(StandardAlertDTO::getDeviceIp)
                .filter(value -> value != null && !value.isBlank()).distinct().count());
        summary.put("levelDistribution", levelDistribution);
        summary.put("trend", trend);
        summary.put("topAlertTypes", typeTop5);
        summary.put("topVendors", vendorTop5);
        return summary;
    }

    private Map<String, Long> countBy(List<StandardAlertDTO> alerts,
                                      Function<StandardAlertDTO, String> classifier) {
        return alerts.stream().map(classifier).filter(value -> value != null && !value.isBlank())
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
    }

    private Map<String, Long> top5(Map<String, Long> source) {
        return source.entrySet().stream()
                .sorted(Map.Entry.comparingByValue(Comparator.reverseOrder()))
                .limit(5)
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                        (left, right) -> left, LinkedHashMap::new));
    }
}
