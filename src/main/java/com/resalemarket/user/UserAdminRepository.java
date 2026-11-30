package com.resalemarket.user;

import com.resalemarket.user.AdminUserCriteria.AdminRoleFilter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The administrator's list of accounts, in native SQL: a text that may match an e-mail address or a name, a status and a role,
 * all optional and combinable. Returns ids only, in order; {@link UserService} loads the rows. Every value is bound; the SQL text is
 * built from fixed fragments. The search text is escaped so that {@code %} and {@code _} mean themselves.
 */
@Repository
class UserAdminRepository {

    private static final String FROM = " FROM users u JOIN user_profiles p ON p.user_id = u.id";
    private static final String IS_ADMINISTRATOR = "EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id = ur.role_id "
            + "WHERE ur.user_id = u.id AND r.name = 'ROLE_ADMIN')";

    private final JdbcClient jdbc;

    UserAdminRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Newest accounts first; the id breaks ties so a page boundary never repeats or skips an account. */
    List<UUID> ids(AdminUserCriteria criteria, int limit, long offset) {
        Where where = where(criteria);
        JdbcClient.StatementSpec statement = jdbc.sql(
                "SELECT u.id" + FROM + where.sql + " ORDER BY u.created_at DESC, u.id LIMIT :limit OFFSET :offset");
        where.params.forEach(statement::param);
        return statement.param("limit", limit).param("offset", offset).query(UUID.class).list();
    }

    long count(AdminUserCriteria criteria) {
        Where where = where(criteria);
        JdbcClient.StatementSpec statement = jdbc.sql("SELECT count(*)" + FROM + where.sql);
        where.params.forEach(statement::param);
        return statement.query(Long.class).single();
    }

    private record Where(String sql, Map<String, Object> params) {
    }

    private static Where where(AdminUserCriteria criteria) {
        List<String> predicates = new ArrayList<>();
        Map<String, Object> params = new LinkedHashMap<>();
        if (criteria.query() != null) {
            String pattern = "%" + escapeLike(criteria.query()) + "%";
            String text = "(u.email ILIKE :pattern ESCAPE '\\' OR p.display_name ILIKE :pattern ESCAPE '\\')";
            params.put("pattern", pattern);
            UUID id = asUuid(criteria.query());
            if (id != null) {
                predicates.add("(u.id = :queryId OR " + text + ")");
                params.put("queryId", id);
            } else {
                predicates.add(text);
            }
        }
        if (criteria.status() != null) {
            predicates.add("u.status = :status");
            params.put("status", criteria.status().name());
        }
        if (criteria.role() == AdminRoleFilter.ADMINISTRATORS) {
            predicates.add(IS_ADMINISTRATOR);
        } else if (criteria.role() == AdminRoleFilter.MEMBERS_ONLY) {
            predicates.add("NOT " + IS_ADMINISTRATOR);
        }
        return new Where(predicates.isEmpty() ? "" : " WHERE " + String.join(" AND ", predicates), params);
    }

    /** So that a search for "50%_off" looks for those characters and not for "anything". */
    static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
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
