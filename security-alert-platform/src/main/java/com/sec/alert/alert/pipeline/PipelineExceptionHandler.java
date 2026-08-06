package com.sec.alert.alert.pipeline;

import com.lmax.disruptor.ExceptionHandler;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class PipelineExceptionHandler implements ExceptionHandler<AlertEvent> {
    @Override
    public void handleEventException(Throwable ex, long sequence, AlertEvent event) {
        log.error("告警流水线处理失败, sequence={}", sequence, ex);
    }

    @Override
    public void handleOnStartException(Throwable ex) {
        log.error("告警流水线启动失败", ex);
    }

    @Override
    public void handleOnShutdownException(Throwable ex) {
        log.error("告警流水线关闭失败", ex);
    }
}
