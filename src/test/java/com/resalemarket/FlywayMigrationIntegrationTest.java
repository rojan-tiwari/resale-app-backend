package com.resalemarket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.resalemarket.support.IntegrationTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runs the real Flyway migrations on a real PostgreSQL and proves the schema enforces the rules the
 * application relies on. Each test rolls back, and each constraint test triggers exactly one violation
 * (PostgreSQL aborts the transaction after the first error).
 */
@IntegrationTest
@Transactional
class FlywayMigrationIntegrationTest {

    private static final List<String> EXPECTED_TABLES = List.of(
            "users", "roles", "user_roles", "user_profiles", "refresh_tokens", "password_reset_tokens",
            "provinces", "districts", "municipalities", "categories", "listings", "listing_images",
            "favorites", "conversations", "messages", "notifications", "listing_reports", "admin_audit_logs",
            "user_totp", "user_recovery_codes");

    @Autowired
    private JdbcTemplate jdbc;

    // ------------------------------------------------------------------ migrations & seed data

    @Test
    void everyMigrationAppliedSuccessfully() {
        Integer failed = jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE NOT success", Integer.class);
        Integer applied = jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE success", Integer.class);

        assertThat(failed).isZero();
        assertThat(applied).isGreaterThanOrEqualTo(17);
    }

    @Test
    void allTablesExist() {
        List<String> tables = jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class);

        assertThat(tables).containsAll(EXPECTED_TABLES);
    }

    @Test
    void seedDataIsLoaded() {
        assertThat(count("roles")).isEqualTo(2);
        assertThat(count("provinces")).isEqualTo(7);
        assertThat(count("districts")).isEqualTo(77);
        assertThat(count("categories WHERE parent_id IS NULL")).isEqualTo(14);
        assertThat(count("categories WHERE parent_id IS NOT NULL")).isGreaterThan(50);
    }

    @Test
    void requiredNepaliCitiesExistAsMajorCities() {
        List<String> majorCities = jdbc.queryForList("SELECT name FROM municipalities WHERE is_major", String.class);

        assertThat(majorCities).contains(
                "Kathmandu", "Lalitpur", "Bhaktapur", "Pokhara", "Bharatpur",
                "Butwal", "Biratnagar", "Dharan", "Hetauda", "Nepalgunj");
    }

    // ------------------------------------------------------------------ integrity rules

    @Test
    void emailMustBeLowerCase() {
        assertThatThrownBy(() -> insertUser("Mixed@Example.com")).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void emailMustBeUnique() {
        insertUser("seller@example.com");

        assertThatThrownBy(() -> insertUser("seller@example.com")).isInstanceOf(DataIntegrityViolationException.class);
    }

    // One rule per test: a violation aborts the surrounding transaction, so a second one in the same test would fail for another reason.

    @Test
    void aRecoveryCodeHashIsUnique() {
        UUID user = insertUser("twostep1@example.com");
        String hash = "a".repeat(64);
        jdbc.update("INSERT INTO user_recovery_codes (user_id, code_hash) VALUES (?, ?)", user, hash);

        assertThatThrownBy(() -> jdbc.update("INSERT INTO user_recovery_codes (user_id, code_hash) VALUES (?, ?)", user, hash))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void anAccountHasAtMostOneAuthenticatorSecret() {
        UUID user = insertUser("twostep2@example.com");
        jdbc.update("INSERT INTO user_totp (user_id, secret_encrypted) VALUES (?, 'x')", user);

        assertThatThrownBy(() -> jdbc.update("INSERT INTO user_totp (user_id, secret_encrypted) VALUES (?, 'y')", user))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void theLastUsedTimeStepCannotBeNegative() {
        UUID user = insertUser("twostep3@example.com");
        jdbc.update("INSERT INTO user_totp (user_id, secret_encrypted) VALUES (?, 'x')", user);

        assertThatThrownBy(() -> jdbc.update("UPDATE user_totp SET last_used_step = -1 WHERE user_id = ?", user))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void theTermsAreRecordedWithTheirVersionOrNotAtAll() {
        UUID user = insertUser("terms@example.com");
        jdbc.update("UPDATE users SET terms_accepted_at = now(), terms_version = '2026-12-01' WHERE id = ?", user);

        assertThatThrownBy(() -> jdbc.update("UPDATE users SET terms_version = NULL WHERE id = ?", user))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aSessionCannotHaveStartedAfterItsToken() {
        UUID user = insertUser("session1@example.com");

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO refresh_tokens (user_id, family_id, token_hash, issued_at, expires_at, family_started_at) "
                        + "VALUES (?, gen_random_uuid(), ?, now(), now() + interval '1 day', now() + interval '1 hour')",
                user, "d".repeat(64)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void everyTokenOfASessionNamesWhenTheSessionBegan() {
        UUID user = insertUser("session2@example.com");

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO refresh_tokens (user_id, family_id, token_hash, issued_at, expires_at) "
                        + "VALUES (?, gen_random_uuid(), ?, now(), now() + interval '1 day')",
                user, "e".repeat(64)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void twoStepRowsNeedAnAccount() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO user_recovery_codes (user_id, code_hash) VALUES (?, ?)", UUID.randomUUID(), "b".repeat(64)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void twoStepRowsGoWithTheirAccount() {
        UUID user = insertUser("twostep4@example.com");
        jdbc.update("INSERT INTO user_totp (user_id, secret_encrypted) VALUES (?, 'x')", user);
        jdbc.update("INSERT INTO user_recovery_codes (user_id, code_hash) VALUES (?, ?)", user, "c".repeat(64));

        jdbc.update("DELETE FROM users WHERE id = ?", user);

        assertThat(count("user_totp WHERE user_id = '" + user + "'")).isZero();
        assertThat(count("user_recovery_codes WHERE user_id = '" + user + "'")).isZero();
    }

    @Test
    void listingSubcategoryMustBelongToItsCategory() {
        UUID seller = insertUser("seller@example.com");

        // "Cars" is a subcategory of Vehicles, not of Mobiles & Tablets.
        assertThatThrownBy(() -> insertListing(seller, "mobiles-tablets", "cars", "Kathmandu"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void listingDistrictMustBelongToItsProvince() {
        UUID seller = insertUser("seller@example.com");
        Integer gandaki = id("provinces", "name", "Gandaki");

        // Kathmandu district is in Bagmati, not Gandaki.
        assertThatThrownBy(() -> insertListing(seller, "vehicles", null, "Kathmandu", gandaki))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void validListingIsAccepted() {
        UUID seller = insertUser("seller@example.com");

        UUID listing = insertListing(seller, "mobiles-tablets", "mobile-phones", "Kathmandu");

        assertThat(listing).isNotNull();
    }

    @Test
    void priceSortIndexesCarryTheTieBreakAndAreLimitedToPublicListings() {
        // V11: "sort by price" needs the date tie-break inside the index (see the migration), one index per direction, both partial
        // over exactly the statuses every public query repeats.
        String asc = indexDefinition("idx_listings_public_price_asc");
        String desc = indexDefinition("idx_listings_public_price_desc");

        assertThat(asc).contains("(price, published_at DESC, id)").contains("status")
                .contains("ACTIVE").contains("RESERVED");
        assertThat(desc).contains("(price DESC, published_at DESC, id)").contains("ACTIVE").contains("RESERVED");
        assertThat(jdbc.queryForList("SELECT indexname FROM pg_indexes WHERE indexname = 'idx_listings_public_price'", String.class))
                .as("the single-column index of V5 was replaced").isEmpty();
    }

    @Test
    void favoriteIsUniquePerUserAndListing() {
        UUID seller = insertUser("seller@example.com");
        UUID buyer = insertUser("buyer@example.com");
        UUID listing = insertListing(seller, "vehicles", "cars", "Kathmandu");
        jdbc.update("INSERT INTO favorites (user_id, listing_id) VALUES (?, ?)", buyer, listing);

        assertThatThrownBy(() -> jdbc.update("INSERT INTO favorites (user_id, listing_id) VALUES (?, ?)", buyer, listing))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void listingCannotHaveMoreThanEightImages() {
        UUID seller = insertUser("seller@example.com");
        UUID listing = insertListing(seller, "vehicles", "cars", "Kathmandu");

        // sort_order is 0-based: 8 would be the ninth image.
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO listing_images (listing_id, storage_key, content_type, size_bytes, sort_order) "
                                + "VALUES (?, 'k/ninth.jpg', 'image/jpeg', 1000, 8)",
                        listing))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void buyerCannotStartAConversationAboutTheirOwnListing() {
        UUID seller = insertUser("seller@example.com");
        UUID listing = insertListing(seller, "vehicles", "cars", "Kathmandu");

        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO conversations (listing_id, buyer_id, seller_id) VALUES (?, ?, ?)",
                        listing, seller, seller))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aMemberHasOneUnreadNewMessageNoticePerConversationUntilItIsRead() {
        UUID member = insertUser("notified@example.com");
        UUID conversation = UUID.randomUUID();
        String insert = "INSERT INTO notifications (user_id, type, title, reference_type, reference_id) "
                + "VALUES (?, 'NEW_MESSAGE', 'New message', 'CONVERSATION', ?)";
        jdbc.update(insert, member, conversation);

        assertThatThrownBy(() -> jdbc.update(insert, member, conversation)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aReadNewMessageNoticeDoesNotBlockTheNextOne() {
        UUID member = insertUser("notified2@example.com");
        UUID conversation = UUID.randomUUID();
        String insert = "INSERT INTO notifications (user_id, type, title, reference_type, reference_id) "
                + "VALUES (?, 'NEW_MESSAGE', 'New message', 'CONVERSATION', ?)";
        jdbc.update(insert, member, conversation);
        jdbc.update("UPDATE notifications SET read_at = now() WHERE user_id = ?", member);

        jdbc.update(insert, member, conversation);

        assertThat(count("notifications WHERE user_id = '" + member + "'")).isEqualTo(2);
    }

    @Test
    void aNotificationReferenceNeedsBothItsKindAndItsId() {
        UUID member = insertUser("notified3@example.com");

        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO notifications (user_id, type, title, reference_type) VALUES (?, 'LISTING_APPROVED', 'x', 'LISTING')", member))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void theAuditTrailCanBeFilteredByActionNewestFirst() {
        assertThat(indexDefinition("idx_admin_audit_logs_action")).contains("(action, created_at DESC)");
    }

    @Test
    void anAuditRecordKeepsItsActorsAddressWhenTheAccountIsDeleted() {
        UUID administrator = insertUser("former-admin@example.com");
        jdbc.update("INSERT INTO admin_audit_logs (actor_id, actor_email, action, target_type) VALUES (?, 'former-admin@example.com', 'USER_SUSPENDED', 'USER')", administrator);

        jdbc.update("DELETE FROM users WHERE id = ?", administrator);

        assertThat(jdbc.queryForObject("SELECT actor_email FROM admin_audit_logs WHERE action = 'USER_SUSPENDED' AND actor_id IS NULL ORDER BY id DESC LIMIT 1", String.class))
                .isEqualTo("former-admin@example.com");
    }

    @Test
    void aReportWithTheReasonOtherNeedsAnExplanation() {
        UUID seller = insertUser("rep-seller@example.com");
        UUID reporter = insertUser("rep-reporter@example.com");
        UUID listing = insertListing(seller, "vehicles", "cars", "Kathmandu");

        assertThatThrownBy(() -> jdbc.update("INSERT INTO listing_reports (listing_id, reporter_id, reason) VALUES (?, ?, 'OTHER')", listing, reporter))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aMemberHasOneUnhandledReportPerListingButMayReportAgainOnceItIsHandled() {
        UUID seller = insertUser("rep-seller2@example.com");
        UUID reporter = insertUser("rep-reporter2@example.com");
        UUID listing = insertListing(seller, "vehicles", "cars", "Kathmandu");
        String insert = "INSERT INTO listing_reports (listing_id, reporter_id, reason) VALUES (?, ?, 'SPAM')";
        jdbc.update(insert, listing, reporter);

        assertThatThrownBy(() -> jdbc.update(insert, listing, reporter)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aHandledReportCanBeFollowedByANewOneAboutTheSameListing() {
        UUID seller = insertUser("rep-seller3@example.com");
        UUID reporter = insertUser("rep-reporter3@example.com");
        UUID listing = insertListing(seller, "vehicles", "cars", "Kathmandu");
        String insert = "INSERT INTO listing_reports (listing_id, reporter_id, reason) VALUES (?, ?, 'SPAM')";
        jdbc.update(insert, listing, reporter);
        jdbc.update("UPDATE listing_reports SET status = 'DISMISSED', reviewed_at = now() WHERE listing_id = ?", listing);

        jdbc.update(insert, listing, reporter);

        assertThat(count("listing_reports WHERE listing_id = '" + listing + "'")).isEqualTo(2);
    }

    @Test
    void aHandledReportMustSayWhenItWasReviewed() {
        UUID seller = insertUser("rep-seller4@example.com");
        UUID reporter = insertUser("rep-reporter4@example.com");
        UUID listing = insertListing(seller, "vehicles", "cars", "Kathmandu");
        jdbc.update("INSERT INTO listing_reports (listing_id, reporter_id, reason) VALUES (?, ?, 'SPAM')", listing, reporter);

        assertThatThrownBy(() -> jdbc.update("UPDATE listing_reports SET status = 'RESOLVED' WHERE listing_id = ?", listing))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void theDashboardCountsWhatHappenedLatelyFromIndexesOnTheCreationTime() {
        assertThat(indexDefinition("idx_users_created_at")).contains("(created_at DESC)");
        assertThat(indexDefinition("idx_listings_created_at")).contains("(created_at DESC)");
        assertThat(indexDefinition("idx_messages_created_at")).contains("(created_at DESC)");
    }

    @Test
    void categoriesAreLimitedToTwoLevels() {
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO categories (parent_id, name, slug) "
                                + "SELECT id, 'Too deep', 'too-deep' FROM categories WHERE slug = 'mobile-phones'"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ------------------------------------------------------------------ helpers

    private int count(String tableAndFilter) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM " + tableAndFilter, Integer.class);
        return count == null ? 0 : count;
    }

    private Integer id(String table, String column, String value) {
        return jdbc.queryForObject("SELECT id FROM " + table + " WHERE " + column + " = ?", Integer.class, value);
    }

    private UUID insertUser(String email) {
        return jdbc.queryForObject(
                "INSERT INTO users (email, password_hash) VALUES (?, 'not-a-real-hash') RETURNING id",
                UUID.class,
                email);
    }

    private UUID insertListing(UUID seller, String categorySlug, String subcategorySlug, String districtName) {
        return insertListing(seller, categorySlug, subcategorySlug, districtName, null);
    }

    /** Inserts a minimal valid listing; {@code provinceOverride} lets a test supply a deliberately wrong province. */
    private UUID insertListing(
            UUID seller, String categorySlug, String subcategorySlug, String districtName, Integer provinceOverride) {
        Integer category = id("categories", "slug", categorySlug);
        Integer subcategory = subcategorySlug == null ? null : id("categories", "slug", subcategorySlug);
        Integer district = id("districts", "name", districtName);
        Integer province = provinceOverride != null
                ? provinceOverride
                : jdbc.queryForObject("SELECT province_id FROM districts WHERE id = ?", Integer.class, district);

        return jdbc.queryForObject(
                "INSERT INTO listings (seller_id, category_id, subcategory_id, title, description, price, "
                        + "item_condition, province_id, district_id) "
                        + "VALUES (?, ?, ?, 'Test listing', 'A test listing', 1000, 'GOOD', ?, ?) RETURNING id",
                UUID.class,
                seller, category, subcategory, province, district);
    }

    private String indexDefinition(String name) {
        List<String> definitions = jdbc.queryForList("SELECT indexdef FROM pg_indexes WHERE indexname = ?", String.class, name);
        assertThat(definitions).as("index %s exists", name).hasSize(1);
        return definitions.get(0);
    }
}
