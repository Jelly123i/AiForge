package com.sec.alert.alert.pipeline;

import com.lmax.disruptor.BlockingWaitStrategy;
import com.lmax.disruptor.EventHandler;
import com.lmax.disruptor.RingBuffer;
import com.lmax.disruptor.dsl.Disruptor;
import com.lmax.disruptor.dsl.ProducerType;
import com.sec.alert.alert.entity.StandardAlertDTO;
import com.sec.alert.alert.repository.AlertRepository;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadFactory;

@Slf4j
@Component
public class AlertPipeline {
    private final Disruptor<AlertEvent> disruptor;
    private final RingBuffer<AlertEvent> ringBuffer;

    public AlertPipeline(AlertRepository repository) {
        ThreadFactory factory = runnable -> Thread.ofPlatform()
                .name("alert-pipeline-", 0).daemon(true).unstarted(runnable);
        disruptor = new Disruptor<>(AlertEvent::new, 1024, factory,
                ProducerType.MULTI, new BlockingWaitStrategy());
        disruptor.handleEventsWith(cleanHandler())
                .then(deduplicateHandler(repository))
                .then(storeHandler(repository));
        disruptor.setDefaultExceptionHandler(new PipelineExceptionHandler());
        ringBuffer = disruptor.start();
    }

    public void publish(List<StandardAlertDTO> alerts) {
        ringBuffer.publishEvent((event, sequence, values) -> event.reset(values), alerts);
    }

    private EventHandler<AlertEvent> cleanHandler() {
        return (event, sequence, endOfBatch) -> event.setAlerts(event.getAlerts().stream()
                .filter(alert -> StringUtils.hasText(alert.getAlertId()) && alert.getAlertTime() != null)
                .peek(alert -> {
                    if (alert.getStatus() == null) alert.setStatus(0);
                    if (alert.getCreateTime() == null) alert.setCreateTime(java.time.LocalDateTime.now());
                }).toList());
    }

    private EventHandler<AlertEvent> deduplicateHandler(AlertRepository repository) {
        return (event, sequence, endOfBatch) -> {
            Set<String> currentBatch = new HashSet<>();
            event.setAlerts(event.getAlerts().stream()
                    .filter(alert -> currentBatch.add(alert.getAlertId()))
                    .filter(alert -> !repository.exists(alert.getAlertId()))
                    .toList());
        };
    }

    private EventHandler<AlertEvent> storeHandler(AlertRepository repository) {
        return (event, sequence, endOfBatch) -> {
            if (!event.getAlerts().isEmpty()) {
                repository.saveAll(event.getAlerts());
                log.info("告警流水线成功入库 {} 条", event.getAlerts().size());
            }
            event.clear();
        };
    }

    @PreDestroy
    public void shutdown() {
        disruptor.shutdown();
    }
}
