package com.recruiter;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Thin helper over JdbcClient. Result keys are the column names (or aliases) in the query. */
@Component
class Db {
    private final JdbcClient jdbc;

    Db(JdbcClient jdbc) { this.jdbc = jdbc; }

    List<Map<String, Object>> list(String sql, Object... params) {
        return jdbc.sql(sql).params(params(params)).query().listOfRows().stream().map(Db::clean).toList();
    }

    Map<String, Object> one(String sql, Object... params) {
        List<Map<String, Object>> rows = list(sql, params);
        return rows.isEmpty() ? null : rows.get(0);
    }

    int exec(String sql, Object... params) {
        return jdbc.sql(sql).params(params(params)).update();
    }

    long insert(String sql, Object... params) {
        return jdbc.sql(sql + " returning id").params(params(params)).query(Long.class).single();
    }

    void audit(String actor, String action, String subject) {
        exec("insert into audit_logs (actor, action, subject) values (?,?,?)", actor, action, subject);
    }

    private static List<Object> params(Object[] values) {
        return java.util.Arrays.stream(values)
                .map(v -> v instanceof Instant i ? Timestamp.from(i) : v).toList();
    }

    private static Map<String, Object> clean(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        row.forEach((k, v) -> out.put(k, v instanceof Timestamp t ? t.toInstant() : v));
        return out;
    }
}
