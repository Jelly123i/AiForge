package com.sec.alert.apimgr.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GeneratedSkillSchemaInitializerTest {
    @Test
    void recognizesOnlyTheExactTwoColumnSourceUniqueIndex() {
        assertThat(GeneratedSkillSchemaInitializer.isSourceUniqueIndexColumns(Set.of("SOURCE_TYPE", "source_id"))).isTrue();
        assertThat(GeneratedSkillSchemaInitializer.isSourceUniqueIndexColumns(
                Set.of("source_type", "source_id", "deleted"))).isFalse();
        assertThat(GeneratedSkillSchemaInitializer.isSourceUniqueIndexColumns(Set.of("source_type", "deleted"))).isFalse();
    }

    @Test
    void removesOlderDuplicateRowsBeforeAddingMissingUniqueConstraint() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.execute(any(org.springframework.jdbc.core.ConnectionCallback.class)))
                .thenReturn(true, false);
        when(jdbcTemplate.query(eq(GeneratedSkillSchemaInitializer.DUPLICATE_SOURCE_SQL),
                org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<GeneratedSkillSchemaInitializer.SourceRow>>any()))
                .thenReturn(List.of(
                        new GeneratedSkillSchemaInitializer.SourceRow(9L, "MANUAL_DEBUG", 1L, 0),
                        new GeneratedSkillSchemaInitializer.SourceRow(8L, "MANUAL_DEBUG", 1L, 1),
                        new GeneratedSkillSchemaInitializer.SourceRow(7L, "AUTOMATION_RUN", 2L, 1)
                ));
        GeneratedSkillSchemaInitializer initializer = new GeneratedSkillSchemaInitializer(jdbcTemplate);

        initializer.ensureSchema();

        verify(jdbcTemplate).update(GeneratedSkillSchemaInitializer.DELETE_BY_ID_SQL, 8L);
        verify(jdbcTemplate, times(1)).execute(GeneratedSkillSchemaInitializer.ADD_UNIQUE_CONSTRAINT_SQL);
    }
}
