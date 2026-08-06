package com.sec.alert.apimgr.service;

import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class AiDocumentParseProgressService {
    private final ConcurrentHashMap<String, Progress> tasks = new ConcurrentHashMap<>();

    public void start(String jobId) {
        if (!StringUtils.hasText(jobId)) return;
        tasks.entrySet().removeIf(entry -> entry.getValue().updatedAt() < Instant.now().minusSeconds(3600).toEpochMilli());
        update(jobId, 5, "正在上传并读取文档…", 0, 0, false, false);
    }

    public void update(String jobId, int percentage, String stage, int completedChunks, int totalChunks) {
        update(jobId, percentage, stage, completedChunks, totalChunks, false, false);
    }

    public void complete(String jobId) {
        update(jobId, 100, "AI 解读完成，正在生成预览…", 0, 0, true, false);
    }

    public void fail(String jobId) {
        update(jobId, 100, "AI 解读失败", 0, 0, true, true);
    }

    public Map<String, Object> get(String jobId) {
        Progress progress = tasks.get(jobId);
        if (progress == null) {
            return Map.of("percentage", 2, "stage", "正在上传文档…", "completed", false, "failed", false);
        }
        return Map.of(
                "percentage", progress.percentage(),
                "stage", progress.stage(),
                "completedChunks", progress.completedChunks(),
                "totalChunks", progress.totalChunks(),
                "completed", progress.completed(),
                "failed", progress.failed()
        );
    }

    private void update(String jobId, int percentage, String stage, int completedChunks, int totalChunks,
                        boolean completed, boolean failed) {
        if (!StringUtils.hasText(jobId)) return;
        Progress previous = tasks.get(jobId);
        int chunksDone = completedChunks == 0 && previous != null ? previous.completedChunks() : completedChunks;
        int chunksTotal = totalChunks == 0 && previous != null ? previous.totalChunks() : totalChunks;
        tasks.put(jobId, new Progress(Math.max(0, Math.min(100, percentage)), stage, chunksDone, chunksTotal,
                completed, failed, System.currentTimeMillis()));
    }

    private record Progress(int percentage, String stage, int completedChunks, int totalChunks,
                            boolean completed, boolean failed, long updatedAt) {
    }
}
