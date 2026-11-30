package com.resalemarket.listing;

import com.resalemarket.listing.entity.ListingStatus;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The administrator's list of listings in native SQL: any status (the public search only ever shows live ones), the title or the id,
 * and a seller, all optional. Ids only, in order; {@link ListingService} loads the rows. Every value is bound.
 *
 * <p>The review queue ({@code PENDING_REVIEW}) is worked oldest first, so nobody waits behind newer submissions; every other view
 * shows the newest first. Both orders end with the id, so a page boundary never repeats or skips a row.
 */
@Repository
class ListingAdminRepository {

    private final JdbcClient jdbc;

    ListingAdminRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<UUID> ids(ListingAdminCriteria criteria, int limit, long offset) {
        Where where = where(criteria);
        String order = criteria.status() == ListingStatus.PENDING_REVIEW ? "l.created_at ASC, l.id" : "l.created_at DESC, l.id";
        JdbcClient.StatementSpec statement = jdbc.sql("SELECT l.id FROM listings l" + where.sql + " ORDER BY " + order + " LIMIT :limit OFFSET :offset");
        where.params.forEach(statement::param);
        return statement.param("limit", limit).param("offset", offset).query(UUID.class).list();
    }

    long count(ListingAdminCriteria criteria) {
        Where where = where(criteria);
        JdbcClient.StatementSpec statement = jdbc.sql("SELECT count(*) FROM listings l" + where.sql);
        where.params.forEach(statement::param);
        return statement.query(Long.class).single();
    }

    private record Where(String sql, Map<String, Object> params) {
    }

    private static Where where(ListingAdminCriteria criteria) {
        List<String> predicates = new ArrayList<>();
        Map<String, Object> params = new LinkedHashMap<>();
        if (criteria.status() != null) {
            predicates.add("l.status = :status");
            params.put("status", criteria.status().name());
        }
        if (criteria.sellerId() != null) {
            predicates.add("l.seller_id = :sellerId");
            params.put("sellerId", criteria.sellerId());
        }
        if (criteria.query() != null) {
            UUID id = asUuid(criteria.query());
            String title = "l.title ILIKE :pattern ESCAPE '\\'";
            params.put("pattern", "%" + ListingSearchRepository.escapeLike(criteria.query()) + "%");
            if (id != null) {
                predicates.add("(l.id = :queryId OR " + title + ")");
                params.put("queryId", id);
            } else {
                predicates.add(title);
            }
        }
        return new Where(predicates.isEmpty() ? "" : " WHERE " + String.join(" AND ", predicates), params);
    }

    private static UUID asUuid(String text) {
        if (text.length() != 36) {
            return null;
        }
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException notAnId) {
            return null;
        }
    }
}
