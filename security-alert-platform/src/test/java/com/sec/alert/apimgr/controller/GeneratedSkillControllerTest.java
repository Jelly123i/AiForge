package com.sec.alert.apimgr.controller;

import com.sec.alert.apimgr.service.SkillGenerationService;
import com.sec.alert.core.common.PageResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class GeneratedSkillControllerTest {
    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private SkillGenerationService skillGenerationService;

    @Test
    void rejectsUnauthenticatedSkillList() throws Exception {
        mockMvc.perform(get("/api/v1/apimgr/skills"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(username = "reader")
    void authenticatedUsersCanListAndReadSkillDetails() throws Exception {
        when(skillGenerationService.pageSkills(1, 20, null, null))
                .thenReturn(new PageResult<>(1, List.of(summary()), 1, 20));
        when(skillGenerationService.detail(7L)).thenReturn(detail());

        mockMvc.perform(get("/api/v1/apimgr/skills"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].skillName").value("Replay orders"))
                .andExpect(jsonPath("$.data.list[0].updateTime").value("2026-08-11T12:30:00"));
        mockMvc.perform(get("/api/v1/apimgr/skills/7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.files['SKILL.md']").value("# Replay orders"))
                .andExpect(jsonPath("$.data.environmentVariables[0]").value("API_KEY"));
    }

    @Test
    @WithMockUser(username = "reader")
    void authenticatedUsersCanDownloadZipWithSafeContentType() throws Exception {
        when(skillGenerationService.archive(7L)).thenReturn(archive());

        byte[] body = mockMvc.perform(get("/api/v1/apimgr/skills/7/download"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/zip"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("Replay%20orders")))
                .andReturn().getResponse().getContentAsByteArray();

        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(body))) {
            ZipEntry entry = input.getNextEntry();
            assertThat(entry.getName()).isEqualTo("SKILL.md");
        }
    }

    @Test
    @WithMockUser(roles = "USER")
    void nonAdminsCannotGenerateOrDeleteSkills() throws Exception {
        mockMvc.perform(post("/api/v1/apimgr/skills/from-debug/9")
                        .contentType(APPLICATION_JSON).content("{\"name\":\"Replay\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/apimgr/skills/7"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "admin", roles = "ADMIN")
    void adminsCanGenerateFromDebugAndAutomationAndDelete() throws Exception {
        when(skillGenerationService.generateAndSaveFromDebug(eq(9L), eq("Replay"), any(), eq(false), eq("admin")))
                .thenReturn(detail());
        when(skillGenerationService.generateAndSaveFromAutomation(eq(10L), eq("Replay"), any(), eq(true), eq("admin")))
                .thenReturn(detail());

        mockMvc.perform(post("/api/v1/apimgr/skills/from-debug/9")
                        .contentType(APPLICATION_JSON).content("{\"name\":\"Replay\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(7));
        mockMvc.perform(post("/api/v1/apimgr/skills/from-automation/10")
                        .contentType(APPLICATION_JSON).content("{\"name\":\"Replay\",\"replace\":true}"))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/v1/apimgr/skills/7"))
                .andExpect(status().isOk());
    }

    private SkillGenerationService.GeneratedSkillSummary summary() {
        return new SkillGenerationService.GeneratedSkillSummary(7L, "Replay orders", "REST", "MANUAL_DEBUG", 9L,
                "admin", LocalDateTime.of(2026, 8, 11, 12, 30));
    }

    private SkillGenerationService.GeneratedSkillDetail detail() {
        return new SkillGenerationService.GeneratedSkillDetail(7L, "Replay orders", "Orders", "MANUAL_DEBUG", 9L,
                "REST", Map.of("SKILL.md", "# Replay orders"), List.of("API_KEY"), "admin");
    }

    private SkillGenerationService.SkillArchive archive() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            zip.putNextEntry(new ZipEntry("SKILL.md"));
            zip.write("# Replay orders".getBytes());
            zip.closeEntry();
        }
        return new SkillGenerationService.SkillArchive("Replay orders", output.toByteArray());
    }
}
