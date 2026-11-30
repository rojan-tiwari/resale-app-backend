package com.resalemarket.dashboard;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The counts behind the dashboards, in a few grouped statements. This is a read model: it reads tables of several modules and writes
 * nothing (see the package comment). Every value is bound. Statuses are written as literals where the partial indexes need the predicate
 * to be provable ({@code status IN ('ACTIVE', 'RESERVED')}, exactly as in {@code V5}).
 */
@Repository
class DashboardRepository {

    /** Days are Nepal days: a member in Kathmandu sees "today" the way the calendar on their wall does. */
    static final String DAY_ZONE = "Asia/Kathmandu";

    private final JdbcClient jdbc;

    DashboardRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------------------------------------------- member

    /** A member's listings: how many in each status, and the views of the ones that are not archived. */
    record MemberListings(Map<String, Long> byStatus, long views) {
    }

    private record StatusRow(String status, long count, long views) {
    }

    MemberListings memberListings(UUID sellerId) {
        List<StatusRow> rows = jdbc.sql("SELECT status, count(*) AS n, coalesce(sum(view_count) FILTER (WHERE status <> 'ARCHIVED'), 0) AS views "
                        + "FROM listings WHERE seller_id = :sellerId GROUP BY status")
                .param("sellerId", sellerId)
                .query((rs, rowNumber) -> new StatusRow(rs.getString("status"), rs.getLong("n"), rs.getLong("views")))
                .list();
        Map<String, Long> byStatus = new HashMap<>();
        long views = 0;
        for (StatusRow row : rows) {
            byStatus.put(row.status(), row.count());
            views += row.views();
        }
        return new MemberListings(byStatus, views);
    }

    /** How many times other members have saved this member's live listings. */
    long favouritesReceived(UUID sellerId) {
        return jdbc.sql("SELECT count(*) FROM favorites f JOIN listings l ON l.id = f.listing_id "
                        + "WHERE l.seller_id = :sellerId AND l.status IN ('ACTIVE', 'RESERVED')")
                .param("sellerId", sellerId)
                .query(Long.class)
                .single();
    }

    long saved(UUID userId) {
        return jdbc.sql("SELECT count(*) FROM favorites WHERE user_id = :userId").param("userId", userId).query(Long.class).single();
    }

    // ------------------------------------------------------------------------------------------------------ administrator

    Map<String, Long> accountsByStatus() {
        return counts("SELECT status, count(*) FROM users GROUP BY status");
    }

    long administrators() {
        return jdbc.sql("SELECT count(*) FROM user_roles ur JOIN roles r ON r.id = ur.role_id WHERE r.name = 'ROLE_ADMIN'").query(Long.class).single();
    }

    long accountsCreatedSince(Instant since) {
        return countSince("users", "created_at", since);
    }

    Map<String, Long> listingsByStatus() {
        return counts("SELECT status, count(*) FROM listings GROUP BY status");
    }

    long listingsCreatedSince(Instant since) {
        return countSince("listings", "created_at", since);
    }

    Map<String, Long> reportsByStatus() {
        return counts("SELECT status, count(*) FROM listing_reports GROUP BY status");
    }

    long reportsHandledSince(Instant since) {
        return jdbc.sql("SELECT count(*) FROM listing_reports WHERE status IN ('RESOLVED', 'DISMISSED') AND reviewed_at >= :since")
                .param("since", utc(since)).query(Long.class).single();
    }

    long conversations() {
        return jdbc.sql("SELECT count(*) FROM conversations").query(Long.class).single();
    }

    long messagesSince(Instant since) {
        return countSince("messages", "created_at", since);
    }

    /** The categories with the most live listings, most first. Served by {@code idx_listings_public_category}. */
    record CategoryTotal(int categoryId, long total) {
    }

    List<CategoryTotal> topCategories(int limit) {
        return jdbc.sql("SELECT category_id, count(*) AS n FROM listings WHERE status IN ('ACTIVE', 'RESERVED') "
                        + "GROUP BY category_id ORDER BY n DESC, category_id LIMIT :limit")
                .param("limit", limit)
                .query((rs, rowNumber) -> new CategoryTotal(rs.getInt("category_id"), rs.getLong("n")))
                .list();
    }

    /**
     * One count per Nepal day for {@code days} days starting at {@code first}, a day with nothing counted as 0. {@code table} is one of
     * two fixed names. The day list is built from whole numbers added to a date, so the session's time zone cannot shift it.
     */
    List<DayTotal> perDay(Table table, LocalDate first, int days) {
        return jdbc.sql("SELECT (CAST(:first AS date) + d.i) AS day, count(t.created_at) AS n "
                        + "FROM generate_series(0, :lastIndex) AS d(i) "
                        + "LEFT JOIN " + table.sqlName + " t ON t.created_at >= ((CAST(:first AS date) + d.i)::timestamp AT TIME ZONE '" + DAY_ZONE + "') "
                        + "AND t.created_at < ((CAST(:first AS date) + d.i + 1)::timestamp AT TIME ZONE '" + DAY_ZONE + "') "
                        + "GROUP BY d.i ORDER BY d.i")
                .param("first", first)
                .param("lastIndex", days - 1)
                .query((rs, rowNumber) -> new DayTotal(rs.getObject("day", LocalDate.class), rs.getLong("n")))
                .list();
    }

    record DayTotal(LocalDate day, long total) {
    }

    /** The two tables the daily chart may count: a fixed set, never text from a request. */
    enum Table {
        USERS("users"),
        LISTINGS("listings");

        private final String sqlName;

        Table(String sqlName) {
            this.sqlName = sqlName;
        }
    }

    // --------------------------------------------------------------------------------------------------------- helpers

    private record KeyCount(String key, long count) {
    }

    private Map<String, Long> counts(String sql) {
        Map<String, Long> counts = new HashMap<>();
        for (KeyCount row : jdbc.sql(sql).query((rs, rowNumber) -> new KeyCount(rs.getString(1), rs.getLong(2))).list()) {
            counts.put(row.key(), row.count());
        }
        return counts;
    }

    /** {@code table} and {@code column} are literals of this class, never request text. */
    private long countSince(String table, String column, Instant since) {
        return jdbc.sql("SELECT count(*) FROM " + table + " WHERE " + column + " >= :since").param("since", utc(since)).query(Long.class).single();
    }

    /** The PostgreSQL driver takes an offset date-time for {@code timestamptz}, not an {@link Instant}. */
    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
