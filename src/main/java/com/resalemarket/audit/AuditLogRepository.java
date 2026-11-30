package com.resalemarket.audit;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The audit trail in plain SQL. The {@code details} column is JSONB and is written and read as text, so no JSON mapper is needed
 * inside the persistence layer. Rows are only ever inserted. The administrator's e-mail address is copied in by the statement itself
 * (a sub-select), which is why this module does not need the {@code user} module.
 */
@Repository
class AuditLogRepository {

    private final JdbcClient jdbc;

    AuditLogRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(UUID actorId, AuditAction action, AuditTarget targetType, String targetId, String detailsJson, String ipAddress) {
        jdbc.sql("""
                        INSERT INTO admin_audit_logs (actor_id, actor_email, action, target_type, target_id, details, ip_address)
                        VALUES (:actorId, (SELECT email FROM users WHERE id = :actorId), :action, :targetType, :targetId,
                                CAST(:details AS jsonb), :ipAddress)
                        """)
                .param("actorId", actorId, java.sql.Types.OTHER)
                .param("action", action.name())
                .param("targetType", targetType.name())
                .param("targetId", targetId)
                .param("details", detailsJson)
                .param("ipAddress", ipAddress)
                .update();
    }

    /** One row as read from the table; {@code details} is still JSON text. */
    record Row(
            long id,
            UUID actorId,
            String actorEmail,
            String action,
            String targetType,
            String targetId,
            String detailsJson,
            String ipAddress,
            Instant createdAt) {
    }

    /** Newest first; the id breaks ties, so paging never repeats or skips a row. */
    List<Row> page(AuditLogFilter filter, int limit, long offset) {
        Where where = where(filter);
        String sql = "SELECT id, actor_id, actor_email, action, target_type, target_id, details::text AS details, ip_address, created_at "
                + "FROM admin_audit_logs" + where.sql + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset";
        JdbcClient.StatementSpec statement = jdbc.sql(sql);
        where.params.forEach(statement::param);
        return statement.param("limit", limit).param("offset", offset)
                .query((rs, rowNumber) -> new Row(
                        rs.getLong("id"),
                        rs.getObject("actor_id", UUID.class),
                        rs.getString("actor_email"),
                        rs.getString("action"),
                        rs.getString("target_type"),
                        rs.getString("target_id"),
                        rs.getString("details"),
                        rs.getString("ip_address"),
                        rs.getObject("created_at", java.time.OffsetDateTime.class).toInstant()))
                .list();
    }

    long count(AuditLogFilter filter) {
        Where where = where(filter);
        JdbcClient.StatementSpec statement = jdbc.sql("SELECT count(*) FROM admin_audit_logs" + where.sql);
        where.params.forEach(statement::param);
        return statement.query(Long.class).single();
    }

    private record Where(String sql, Map<String, Object> params) {
    }

    /** The predicates are fixed text; every value is bound. */
    private static Where where(AuditLogFilter filter) {
        List<String> predicates = new ArrayList<>();
        Map<String, Object> params = new LinkedHashMap<>();
        if (filter.action() != null) {
            predicates.add("action = :action");
            params.put("action", filter.action().name());
        }
        if (filter.targetType() != null) {
            predicates.add("target_type = :targetType");
            params.put("targetType", filter.targetType().name());
        }
        if (filter.targetId() != null) {
            predicates.add("target_id = :targetId");
            params.put("targetId", filter.targetId());
        }
        if (filter.actorId() != null) {
            predicates.add("actor_id = :actorId");
            params.put("actorId", filter.actorId());
        }
        return new Where(predicates.isEmpty() ? "" : " WHERE " + String.join(" AND ", predicates), params);
    }
}
