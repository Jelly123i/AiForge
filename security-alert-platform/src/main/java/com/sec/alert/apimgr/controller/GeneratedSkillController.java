package com.sec.alert.apimgr.controller;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.sec.alert.apimgr.service.SkillGenerationService;
import com.sec.alert.core.common.PageResult;
import com.sec.alert.core.common.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/apimgr/skills")
@RequiredArgsConstructor
public class GeneratedSkillController {
    private final SkillGenerationService skillGenerationService;

    @PostMapping("/from-debug/{executionId}")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<SkillGenerationService.GeneratedSkillDetail> fromDebug(@PathVariable Long executionId,
                                                                          @RequestBody SkillRequest request) {
        return Result.success(skillGenerationService.generateAndSaveFromDebug(executionId, request.name(),
                request.description(), request.replace(), operator()));
    }

    @PostMapping("/from-automation/{runId}")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<SkillGenerationService.GeneratedSkillDetail> fromAutomation(@PathVariable Long runId,
                                                                                @RequestBody SkillRequest request) {
        return Result.success(skillGenerationService.generateAndSaveFromAutomation(runId, request.name(),
                request.description(), request.replace(), operator()));
    }

    @GetMapping
    public Result<PageResult<SkillGenerationService.GeneratedSkillSummary>> list(
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "20") long pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String sourceType) {
        return Result.success(skillGenerationService.pageSkills(pageNum, pageSize, keyword, sourceType));
    }

    @GetMapping("/{id}")
    public Result<SkillGenerationService.GeneratedSkillDetail> detail(@PathVariable Long id) {
        return Result.success(skillGenerationService.detail(id));
    }

    @GetMapping("/{id}/download")
    public ResponseEntity<byte[]> download(@PathVariable Long id) {
        SkillGenerationService.SkillArchive archive = skillGenerationService.archive(id);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(archive.fileName(), java.nio.charset.StandardCharsets.UTF_8).build().toString())
                .body(archive.content());
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> delete(@PathVariable Long id) {
        skillGenerationService.delete(id);
        return Result.success();
    }

    private String operator() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication == null ? "system" : authentication.getName();
    }

    public record SkillRequest(String name, String description, @JsonProperty("replace") Boolean replaceRequested) {
        public boolean replace() {
            return Boolean.TRUE.equals(replaceRequested);
        }
    }
}
