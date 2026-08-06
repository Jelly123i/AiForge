package com.sec.alert.apimgr.adapter.config;

import com.sec.alert.core.common.BusinessException;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApiDebugDatabaseExecutorTest {
    @Test
    void executesReadOnlyQueryAndExportsFirstRowVariables() throws Exception {
        String jdbcUrl = "jdbc:h2:mem:debug_executor;DB_CLOSE_DELAY=-1";
        try (var connection = DriverManager.getConnection(jdbcUrl);
             var statement = connection.createStatement()) {
            statement.execute("create table sample(id int primary key, name varchar(32))");
            statement.execute("insert into sample values(1, 'alpha')");
        }
        Map<String, Object> variables = new LinkedHashMap<>();
        Map<String, Object> result = new ApiDebugDatabaseExecutor().execute(Map.of(
                "jdbcUrl", jdbcUrl,
                "content", "select id, name from sample",
                "variablePrefix", "db_"), variables);

        assertThat(result.get("status")).isEqualTo("SUCCESS");
        assertThat(result.get("rowCount")).isEqualTo(1);
        assertThat(variables).containsEntry("db_ID", 1).containsEntry("db_NAME", "alpha");
    }

    @Test
    void rejectsWriteStatements() {
        assertThatThrownBy(() -> new ApiDebugDatabaseExecutor().execute(Map.of(
                "jdbcUrl", "jdbc:h2:mem:blocked",
                "content", "delete from sample"), new LinkedHashMap<>()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("仅允许");
    }
}
