package com.sec.alert.apimgr.adapter.config;

import com.sec.alert.core.common.BusinessException;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Component
public class ApiDebugDatabaseExecutor {
    private static final int MAX_ROWS = 100;

    public Map<String, Object> execute(Map<String, Object> operation, Map<String, Object> variables) {
        String jdbcUrl = text(operation.get("jdbcUrl"));
        String username = text(operation.get("username"));
        String password = text(operation.get("password"));
        String sql = text(operation.get("content")).trim();
        if (!StringUtils.hasText(jdbcUrl)) throw new BusinessException(400, "数据库操作必须配置 JDBC URL");
        if (!jdbcUrl.startsWith("jdbc:mysql:") && !jdbcUrl.startsWith("jdbc:h2:")) {
            throw new BusinessException(400, "调试数据库目前仅支持 MySQL 和 H2");
        }
        validateReadOnlySql(sql);
        long started = System.nanoTime();
        try (Connection connection = StringUtils.hasText(username)
                ? DriverManager.getConnection(jdbcUrl, username, password)
                : DriverManager.getConnection(jdbcUrl)) {
            try {
                connection.setReadOnly(true);
            } catch (Exception ignored) {
                // 部分 JDBC 驱动不支持只读标记，仍由 SQL 白名单限制写操作。
            }
            try (Statement statement = connection.createStatement()) {
                statement.setMaxRows(MAX_ROWS);
                statement.setQueryTimeout(10);
                try (ResultSet resultSet = statement.executeQuery(sql)) {
                    List<Map<String, Object>> rows = rows(resultSet);
                    String variablePrefix = text(operation.get("variablePrefix")).trim();
                    if (StringUtils.hasText(variablePrefix) && !rows.isEmpty()) {
                        rows.getFirst().forEach((key, value) ->
                                variables.put(variablePrefix + key, value));
                    }
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("status", "SUCCESS");
                    result.put("rowCount", rows.size());
                    result.put("rows", rows);
                    result.put("truncated", rows.size() >= MAX_ROWS);
                    result.put("costTime", (System.nanoTime() - started) / 1_000_000);
                    return result;
                }
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(400, "数据库只读查询失败: " + e.getMessage());
        }
    }

    private void validateReadOnlySql(String sql) {
        if (!StringUtils.hasText(sql)) throw new BusinessException(400, "SQL 语句不能为空");
        String normalized = sql.stripLeading().toLowerCase(Locale.ROOT);
        if (!(normalized.startsWith("select ") || normalized.startsWith("with ")
                || normalized.startsWith("show ") || normalized.startsWith("describe ")
                || normalized.startsWith("desc ") || normalized.startsWith("explain "))) {
            throw new BusinessException(400, "数据库调试仅允许 SELECT/WITH/SHOW/DESCRIBE/EXPLAIN 只读语句");
        }
        String withoutTrailing = normalized.replaceFirst(";\\s*$", "");
        if (withoutTrailing.contains(";")) throw new BusinessException(400, "数据库调试不允许执行多条 SQL");
        if (withoutTrailing.matches("(?s).*\\b(insert|update|delete|drop|alter|truncate|create|grant|revoke|merge|call)\\b.*")) {
            throw new BusinessException(400, "检测到写入或结构变更关键字，已拒绝执行");
        }
    }

    private List<Map<String, Object>> rows(ResultSet resultSet) throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        ResultSetMetaData metadata = resultSet.getMetaData();
        int columns = metadata.getColumnCount();
        while (resultSet.next() && rows.size() < MAX_ROWS) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int index = 1; index <= columns; index++) {
                row.put(metadata.getColumnLabel(index), resultSet.getObject(index));
            }
            rows.add(row);
        }
        return rows;
    }

    private String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
