package com.resalemarket.report;

import com.resalemarket.report.entity.ReportStatus;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The administrator's queue of reports in native SQL (optional, combinable filters), ids only and in order; {@link ReportService} loads
 * the rows. Reports that wait for a decision are worked oldest first; handled ones are shown newest first. Both end with the id, so a
 * page boundary never repeats or skips a report.
 */
@Repository
class ReportAdminRepository {

    private final JdbcClient jdbc;

    ReportAdminRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<UUID> ids(ReportCriteria criteria, int limit, long offset) {
        Where where = where(criteria);
        boolean queue = criteria.status() != null && ReportStatus.UNHANDLED.contains(criteria.status());
        String order = queue ? "r.created_at ASC, r.id" : "r.created_at DESC, r.id";
        JdbcClient.StatementSpec statement = jdbc.sql("SELECT r.id FROM listing_reports r" + where.sql + " ORDER BY " + order + " LIMIT :limit OFFSET :offset");
        where.params.forEach(statement::param);
        return statement.param("limit", limit).param("offset", offset).query(UUID.class).list();
    }

    long count(ReportCriteria criteria) {
        Where where = where(criteria);
        JdbcClient.StatementSpec statement = jdbc.sql("SELECT count(*) FROM listing_reports r" + where.sql);
        where.params.forEach(statement::param);
        return statement.query(Long.class).single();
    }

    private record Where(String sql, Map<String, Object> params) {
    }

    private static Where where(ReportCriteria criteria) {
        List<String> predicates = new ArrayList<>();
        Map<String, Object> params = new LinkedHashMap<>();
        if (criteria.status() != null) {
            predicates.add("r.status = :status");
            params.put("status", criteria.status().name());
        }
        if (criteria.reason() != null) {
            predicates.add("r.reason = :reason");
            params.put("reason", criteria.reason().name());
        }
        if (criteria.listingId() != null) {
            predicates.add("r.listing_id = :listingId");
            params.put("listingId", criteria.listingId());
        }
        return new Where(predicates.isEmpty() ? "" : " WHERE " + String.join(" AND ", predicates), params);
    }
}
