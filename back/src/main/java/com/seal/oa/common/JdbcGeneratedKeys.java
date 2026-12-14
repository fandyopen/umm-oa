package com.seal.oa.common;

import org.springframework.jdbc.support.KeyHolder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

/** Reads generated keys without assuming a driver's generated-column label. */
public final class JdbcGeneratedKeys {
    private JdbcGeneratedKeys() {
    }

    public static Object value(KeyHolder holder, String column) {
        List<Map<String, Object>> rows = holder.getKeyList();
        if (rows.isEmpty()) return null;
        Map<String, Object> generated = rows.get(0);
        if (column != null && !column.isBlank()) {
            for (Map.Entry<String, Object> entry : generated.entrySet()) {
                if (column.equalsIgnoreCase(entry.getKey())) return entry.getValue();
            }
        }
        if (generated.size() == 1) return generated.values().iterator().next();
        for (Map.Entry<String, Object> entry : generated.entrySet()) {
            if ("generated_key".equalsIgnoreCase(entry.getKey())) return entry.getValue();
        }
        return null;
    }

    public static long requireLong(KeyHolder holder, String message) {
        return requireLong(holder, null, message);
    }

    public static long requireLong(KeyHolder holder, String column, String message) {
        Object value = value(holder, column);
        if (value instanceof Number number) return number.longValue();
        if (value != null) {
            try {
                return Long.parseLong(String.valueOf(value));
            } catch (NumberFormatException ignored) {
                // Report one consistent application error for all JDBC drivers.
            }
        }
        throw new ApiException(500, message);
    }

    public static long insert(JdbcTemplate jdbc, String sql, String message, Object... args) {
        return insert(jdbc, sql, null, message, args);
    }

    public static long insert(JdbcTemplate jdbc, String sql, String column, String message, Object... args) {
        KeyHolder holder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = column == null || column.isBlank()
                    ? connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)
                    : connection.prepareStatement(sql, new String[] {column});
            for (int index = 0; index < args.length; index++) statement.setObject(index + 1, args[index]);
            return statement;
        }, holder);
        return requireLong(holder, column == null || column.isBlank() ? "id" : column, message);
    }

}
