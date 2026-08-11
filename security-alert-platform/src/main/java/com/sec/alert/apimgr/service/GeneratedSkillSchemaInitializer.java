package com.sec.alert.apimgr.service;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
public class GeneratedSkillSchemaInitializer implements ApplicationRunner {
    static final String DUPLICATE_SOURCE_SQL = "SELECT id, source_type, source_id, deleted FROM sec_generated_skill "
            + "ORDER BY source_type, source_id, CASE WHEN deleted = 0 THEN 0 ELSE 1 END, id DESC";
    static final String DELETE_BY_ID_SQL = "DELETE FROM sec_generated_skill WHERE id = ?";
    static final String ADD_UNIQUE_CONSTRAINT_SQL = "ALTER TABLE sec_generated_skill "
            + "ADD CONSTRAINT uk_generated_skill_source UNIQUE (source_type, source_id)";

    private final JdbcTemplate jdbcTemplate;

    public GeneratedSkillSchemaInitializer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        ensureSchema();
    }

    void ensureSchema() {
        if (!tableExists() || uniqueSourceConstraintExists()) return;
        removeDuplicateSources();
        jdbcTemplate.execute(ADD_UNIQUE_CONSTRAINT_SQL);
    }

    private boolean tableExists() {
        return Boolean.TRUE.equals(jdbcTemplate.execute((ConnectionCallback<Boolean>) connection ->
                hasTable(connection.getMetaData(), connection.getCatalog())));
    }

    private boolean uniqueSourceConstraintExists() {
        return Boolean.TRUE.equals(jdbcTemplate.execute((ConnectionCallback<Boolean>) connection ->
                hasUniqueSourceIndex(connection.getMetaData(), connection.getCatalog())));
    }

    private boolean hasTable(DatabaseMetaData metadata, String catalog) throws SQLException {
        for (String name : List.of("sec_generated_skill", "SEC_GENERATED_SKILL")) {
            try (ResultSet tables = metadata.getTables(catalog, null, name, new String[]{"TABLE"})) {
                if (tables.next()) return true;
            }
        }
        return false;
    }

    private boolean hasUniqueSourceIndex(DatabaseMetaData metadata, String catalog) throws SQLException {
        Map<String, Set<String>> indexColumns = new HashMap<>();
        for (String name : List.of("sec_generated_skill", "SEC_GENERATED_SKILL")) {
            try (ResultSet indexes = metadata.getIndexInfo(catalog, null, name, true, false)) {
                while (indexes.next()) {
                    String indexName = indexes.getString("INDEX_NAME");
                    String columnName = indexes.getString("COLUMN_NAME");
                    if (indexName != null && columnName != null) {
                        indexColumns.computeIfAbsent(indexName, ignored -> new HashSet<>()).add(columnName.toLowerCase(Locale.ROOT));
                    }
                }
            }
        }
        return indexColumns.values().stream().anyMatch(GeneratedSkillSchemaInitializer::isSourceUniqueIndexColumns);
    }

    static boolean isSourceUniqueIndexColumns(Set<String> columns) {
        Set<String> normalized = new HashSet<>();
        for (String column : columns) {
            if (column != null) normalized.add(column.toLowerCase(Locale.ROOT));
        }
        return normalized.equals(Set.of("source_type", "source_id"));
    }

    private void removeDuplicateSources() {
        Set<String> retainedSources = new HashSet<>();
        List<SourceRow> rows = jdbcTemplate.query(DUPLICATE_SOURCE_SQL,
                (resultSet, rowNumber) -> new SourceRow(resultSet.getLong("id"), resultSet.getString("source_type"),
                        resultSet.getLong("source_id"), resultSet.getInt("deleted")));
        for (SourceRow row : rows) {
            if (!retainedSources.add(row.sourceType() + "\u0000" + row.sourceId())) {
                jdbcTemplate.update(DELETE_BY_ID_SQL, row.id());
            }
        }
    }

    record SourceRow(Long id, String sourceType, Long sourceId, Integer deleted) {
    }
}
