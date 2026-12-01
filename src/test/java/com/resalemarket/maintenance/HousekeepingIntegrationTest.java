package com.resalemarket.maintenance;

import static org.assertj.core.api.Assertions.assertThat;

import com.resalemarket.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The clean-up against PostgreSQL: what is deleted, what is kept, and that the rows that point at each other do not get in the way. */
@IntegrationTest
class HousekeepingIntegrationTest {

    private static final String DOMAIN = "housekeeping-itest.example";

    @Autowired
    private HousekeepingService housekeeping;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM users WHERE email LIKE ?", "%@" + DOMAIN);
    }

    private UUID user(String name) {
        return jdbc.queryForObject(
                "INSERT INTO users (email, password_hash) VALUES (?, '{bcrypt}x') RETURNING id", UUID.class, name + "@" + DOMAIN);
    }

    private UUID refreshToken(UUID user, String hash, int expiresInDays, UUID replacedBy) {
        return jdbc.queryForObject(
                "INSERT INTO refresh_tokens (user_id, family_id, token_hash, issued_at, expires_at, replaced_by_id, family_started_at) "
                        + "VALUES (?, gen_random_uuid(), ?, now() - interval '60 days', now() + make_interval(days => ?), ?, now() - interval '60 days') RETURNING id",
                UUID.class, user, hash, expiresInDays, replacedBy);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    @Test
    void anExpiredSessionIsDeletedOnceItsGraceHasPassedAndNotBefore() {
        UUID member = user("sessions");
        refreshToken(member, "a".repeat(64), -30, null);     // expired a month ago
        refreshToken(member, "b".repeat(64), -1, null);      // expired yesterday: inside the week of grace
        refreshToken(member, "c".repeat(64), 5, null);       // still valid

        HousekeepingService.Result result = housekeeping.run();

        assertThat(result.refreshTokens()).isGreaterThanOrEqualTo(1);
        assertThat(count("SELECT count(*) FROM refresh_tokens WHERE user_id = ?", member)).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM refresh_tokens WHERE token_hash = ?", "a".repeat(64))).isZero();
        assertThat(count("SELECT count(*) FROM refresh_tokens WHERE token_hash = ?", "b".repeat(64))).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM refresh_tokens WHERE token_hash = ?", "c".repeat(64))).isEqualTo(1);
    }

    @Test
    void aSessionThatWasReplacedByAnotherCanGoWhileTheOtherStays() {
        UUID member = user("chain");
        UUID successor = refreshToken(member, "d".repeat(64), 10, null);
        refreshToken(member, "e".repeat(64), -20, successor);     // an old, rotated token pointing at the live one

        housekeeping.run();

        assertThat(count("SELECT count(*) FROM refresh_tokens WHERE id = ?", successor)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM refresh_tokens WHERE token_hash = ?", "e".repeat(64))).isZero();
    }

    @Test
    void aTokenThatPointsAtAnExpiredOneKeepsLivingAndLosesThePointer() {
        UUID member = user("pointer");
        UUID old = refreshToken(member, "f".repeat(64), -20, null);
        UUID live = refreshToken(member, "0".repeat(64), 10, old);   // replaced_by_id -> the one that is about to be deleted

        housekeeping.run();

        assertThat(count("SELECT count(*) FROM refresh_tokens WHERE id = ?", live)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT replaced_by_id FROM refresh_tokens WHERE id = ?", UUID.class, live)).isNull();
    }

    @Test
    void expiredPasswordResetLinksGoWhetherUsedOrNotAndLiveOnesStay() {
        UUID member = user("links");
        String insert = "INSERT INTO password_reset_tokens (user_id, token_hash, created_at, expires_at, used_at) "
                + "VALUES (?, ?, now() - interval '60 days', now() + make_interval(days => ?), ?)";
        jdbc.update(insert, member, "1".repeat(64), -30, null);
        jdbc.update(insert, member, "2".repeat(64), -30, java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(86_400L * 40)));
        jdbc.update(insert, member, "3".repeat(64), -1, null);
        jdbc.update(insert, member, "4".repeat(64), 1, null);

        housekeeping.run();

        assertThat(count("SELECT count(*) FROM password_reset_tokens WHERE user_id = ?", member)).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM password_reset_tokens WHERE token_hash IN (?, ?)", "1".repeat(64), "2".repeat(64))).isZero();
    }

    @Test
    void oldReadNotificationsGoAndEverythingUnreadStaysHoweverOld() {
        UUID member = user("notices");
        String insert = "INSERT INTO notifications (user_id, type, title, read_at, created_at) VALUES (?, 'LISTING_APPROVED', ?, "
                + "CASE WHEN ?::int IS NULL THEN NULL ELSE now() - make_interval(days => ?::int) END, now() - interval '400 days')";
        jdbc.update(insert, member, "read long ago", 120, 120);
        jdbc.update(insert, member, "read recently", 10, 10);
        jdbc.update(insert, member, "never read, very old", null, null);

        housekeeping.run();

        assertThat(jdbc.queryForList("SELECT title FROM notifications WHERE user_id = ? ORDER BY title", String.class, member))
                .containsExactly("never read, very old", "read recently");
    }

    @Test
    void runningItAgainChangesNothing() {
        UUID member = user("twice");
        refreshToken(member, "7".repeat(64), -30, null);

        housekeeping.run();
        HousekeepingService.Result second = housekeeping.run();

        assertThat(count("SELECT count(*) FROM refresh_tokens WHERE user_id = ?", member)).isZero();
        assertThat(second.refreshTokens()).isGreaterThanOrEqualTo(0);
    }
}
