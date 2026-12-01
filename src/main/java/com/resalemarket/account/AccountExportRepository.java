package com.resalemarket.account;

import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Everything the marketplace holds about one person, read straight from the tables of the modules that own it (a read model, see the package
 * description). Columns are listed by name on purpose: nothing is exported by accident when a column is added, and the integration test fails
 * when one of these is renamed. Secrets (the password hash, the authenticator secret, session tokens) are never selected.
 */
@Repository
class AccountExportRepository {

    private final JdbcClient jdbc;

    AccountExportRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Map<String, Object> account(UUID id) {
        List<Map<String, Object>> rows = rows("""
                SELECT u.id, u.email, u.status, u.created_at AS "createdAt", u.last_login_at AS "lastLoginAt",
                       u.terms_accepted_at AS "termsAcceptedAt", u.terms_version AS "termsVersion",
                       p.display_name AS "displayName", p.phone, p.show_phone AS "phoneShownOnProfile", p.bio,
                       pr.name AS province, d.name AS district, m.name AS municipality
                FROM users u
                JOIN user_profiles p ON p.user_id = u.id
                LEFT JOIN provinces pr ON pr.id = p.province_id
                LEFT JOIN districts d ON d.id = p.district_id
                LEFT JOIN municipalities m ON m.id = p.municipality_id
                WHERE u.id = :id
                """, id);
        Map<String, Object> account = new LinkedHashMap<>(rows.isEmpty() ? Map.of() : rows.get(0));
        account.put("roles", jdbc.sql("SELECT r.name FROM user_roles ur JOIN roles r ON r.id = ur.role_id WHERE ur.user_id = :id ORDER BY r.name")
                .param("id", id).query(String.class).list());
        return account;
    }

    List<Map<String, Object>> listings(UUID id) {
        return rows("""
                SELECT l.id, l.title, l.description, l.price, l.currency, l.price_type AS "priceType", l.item_condition AS "condition",
                       l.category_id AS "categoryId", l.subcategory_id AS "subcategoryId", l.province_id AS "provinceId",
                       l.district_id AS "districtId", l.municipality_id AS "municipalityId", l.locality, l.status,
                       l.view_count AS "views", l.rejection_reason AS "rejectionReason", l.published_at AS "publishedAt",
                       l.sold_at AS "soldAt", l.created_at AS "createdAt", l.updated_at AS "updatedAt"
                FROM listings l WHERE l.seller_id = :id ORDER BY l.created_at
                """, id);
    }

    List<Map<String, Object>> listingPhotos(UUID id) {
        return rows("""
                SELECT i.id, i.listing_id AS "listingId", i.content_type AS "contentType", i.size_bytes AS "sizeBytes", i.width, i.height,
                       i.sort_order AS position, i.is_primary AS "isMainPhoto", i.created_at AS "createdAt"
                FROM listing_images i JOIN listings l ON l.id = i.listing_id
                WHERE l.seller_id = :id ORDER BY i.listing_id, i.sort_order
                """, id);
    }

    List<Map<String, Object>> favourites(UUID id) {
        return rows("SELECT f.listing_id AS \"listingId\", f.created_at AS \"savedAt\" FROM favorites f WHERE f.user_id = :id ORDER BY f.created_at", id);
    }

    /** The conversations the person is in, by their own role: the other person is not named, because their details are theirs. */
    List<Map<String, Object>> conversations(UUID id) {
        return rows("""
                SELECT c.id, c.listing_id AS "listingId", CASE WHEN c.buyer_id = :id THEN 'BUYER' ELSE 'SELLER' END AS "yourRole",
                       c.created_at AS "startedAt", c.last_message_at AS "lastMessageAt"
                FROM conversations c WHERE c.buyer_id = :id OR c.seller_id = :id ORDER BY c.created_at
                """, id);
    }

    List<Map<String, Object>> messagesSent(UUID id) {
        return rows("""
                SELECT m.id, m.conversation_id AS "conversationId", m.body, m.created_at AS "sentAt", m.read_at AS "readAt"
                FROM messages m WHERE m.sender_id = :id ORDER BY m.created_at
                """, id);
    }

    List<Map<String, Object>> notifications(UUID id) {
        return rows("""
                SELECT n.id, n.type, n.title, n.body, n.reference_type AS "referenceType", n.reference_id AS "referenceId",
                       n.read_at AS "readAt", n.created_at AS "createdAt"
                FROM notifications n WHERE n.user_id = :id ORDER BY n.created_at
                """, id);
    }

    List<Map<String, Object>> reportsFiled(UUID id) {
        return rows("""
                SELECT r.id, r.listing_id AS "listingId", r.reason, r.description, r.status, r.resolution_note AS "resolutionNote",
                       r.created_at AS "filedAt", r.reviewed_at AS "reviewedAt"
                FROM listing_reports r WHERE r.reporter_id = :id ORDER BY r.created_at
                """, id);
    }

    /** The sessions of the person, with the address and browser each one remembers; never the tokens or their hashes. */
    List<Map<String, Object>> sessions(UUID id) {
        return rows("""
                SELECT t.id, t.issued_at AS "startedAt", t.expires_at AS "expiresAt", t.revoked_at AS "endedAt",
                       t.revoked_reason AS "endedBecause", t.ip_address AS "ipAddress", t.user_agent AS "browser"
                FROM refresh_tokens t WHERE t.user_id = :id ORDER BY t.issued_at
                """, id);
    }

    private List<Map<String, Object>> rows(String sql, UUID id) {
        return jdbc.sql(sql).param("id", id).query().listOfRows().stream().map(AccountExportRepository::plain).toList();
    }

    /** Times as ISO-8601 text in UTC, so the file reads the same everywhere and does not depend on a driver's classes. */
    private static Map<String, Object> plain(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        row.forEach((key, value) -> {
            if (value instanceof Timestamp timestamp) {
                out.put(key, timestamp.toInstant().toString());
            } else if (value instanceof OffsetDateTime time) {
                out.put(key, time.toInstant().toString());
            } else {
                out.put(key, value);
            }
        });
        return out;
    }
}
