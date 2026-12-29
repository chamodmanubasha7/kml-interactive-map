package com.kmlmap.platform.core;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.RecordComponent;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Plain SQL for the land intelligence tables: rows become Java records (column {@code created_at} fills the
 * component {@code createdAt}), and JSON columns become {@link JsonNode}. Values are always sent as parameters.
 */
@Component
public class Db {

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public Db(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public JsonMapper json() {
        return json;
    }

    public <T> List<T> list(Class<T> type, String sql, Object... args) {
        return jdbc.query(sql, mapper(type), convert(args));
    }

    public <T> Optional<T> one(Class<T> type, String sql, Object... args) {
        return list(type, sql, args).stream().filter(Objects::nonNull).findFirst();
    }

    public long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, convert(args));
        return n == null ? 0 : n;
    }

    public int run(String sql, Object... args) {
        return jdbc.update(sql, convert(args));
    }

    /** Runs an INSERT and returns the new row's number. */
    public long insert(String sql, Object... args) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        Object[] values = convert(args);
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < values.length; i++) {
                ps.setObject(i + 1, values[i]);
            }
            return ps;
        }, key);
        return Objects.requireNonNull(key.getKey()).longValue();
    }

    private Object[] convert(Object[] args) {
        Object[] out = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            Object a = args[i];
            out[i] = switch (a) {
                case Instant t -> Timestamp.from(t);
                case Enum<?> e -> e.name();
                case JsonNode n -> n.toString();
                case Map<?, ?> m -> json.writeValueAsString(m);
                case Collection<?> c -> json.writeValueAsString(c);
                case Record r -> json.writeValueAsString(r);
                case null, default -> a;
            };
        }
        return out;
    }

    private <T> RowMapper<T> mapper(Class<T> type) {
        if (!type.isRecord()) {
            return (rs, i) -> type.cast(value(rs, 1, type));
        }
        RecordComponent[] parts = type.getRecordComponents();
        Class<?>[] types = new Class<?>[parts.length];
        String[] columns = new String[parts.length];
        for (int i = 0; i < parts.length; i++) {
            types[i] = parts[i].getType();
            columns[i] = parts[i].getName().replaceAll("([A-Z])", "_$1").toLowerCase(java.util.Locale.ROOT);
        }
        return (rs, row) -> {
            Object[] values = new Object[parts.length];
            for (int i = 0; i < parts.length; i++) {
                values[i] = value(rs, rs.findColumn(columns[i]), types[i]);
            }
            try {
                var constructor = type.getDeclaredConstructor(types);
                constructor.setAccessible(true);
                return constructor.newInstance(values);
            } catch (ReflectiveOperationException e) {
                throw new SQLException("A row could not be read as " + type.getSimpleName(), e);
            }
        };
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Object value(ResultSet rs, int column, Class<?> type) throws SQLException {
        Object v;
        if (type == String.class) {
            v = rs.getString(column);
        } else if (type == long.class || type == Long.class) {
            v = rs.getLong(column);
        } else if (type == int.class || type == Integer.class) {
            v = rs.getInt(column);
        } else if (type == double.class || type == Double.class) {
            v = rs.getDouble(column);
        } else if (type == boolean.class || type == Boolean.class) {
            v = rs.getBoolean(column);
        } else if (type == Instant.class) {
            Timestamp t = rs.getTimestamp(column);
            return t == null ? null : t.toInstant();
        } else if (type.isEnum()) {
            String s = rs.getString(column);
            return s == null ? null : Enum.valueOf((Class) type, s);
        } else if (type == JsonNode.class) {
            String s = rs.getString(column);
            return s == null ? null : json.readTree(s);
        } else {
            throw new SQLException("No conversion for " + type);
        }
        return rs.wasNull() && !type.isPrimitive() ? null : v;
    }
}
