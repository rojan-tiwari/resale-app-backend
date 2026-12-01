package com.resalemarket.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.resalemarket.listing.ListingIntegrationSupportAccess;
import com.resalemarket.support.IntegrationTest;
import com.resalemarket.support.TestAccounts;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** Taking a copy of one's data and deleting the account, end to end against PostgreSQL. */
@IntegrationTest
class AccountApiIntegrationTest extends ListingIntegrationSupportAccess {

    private static final String EXPORT = "/api/v1/users/me/export";
    private static final String DELETE = "/api/v1/users/me/delete";

    private ResultActions delete(Member who, String password) throws Exception {
        return postJson(DELETE, who, Map.of("currentPassword", password));
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    /** A seller with a live ad and photos, who also saved somebody's ad, wrote to them, filed a report and has a notice. Returns the seller. */
    private Member busyMember(String name, Member other, String otherListing) throws Exception {
        Member member = member(name);
        String listing = publishedListing(member);
        postJson("/api/v1/favorites/" + otherListing, member, Map.of()).andExpect(status().is2xxSuccessful());
        String conversation = JsonPath.read(
                postJson("/api/v1/conversations", member, Map.of("listingId", otherListing)).andReturn().getResponse().getContentAsString(), "$.id");
        postJson("/api/v1/conversations/" + conversation + "/messages", member, Map.of("body", "Is the " + name + " bargain still on?")).andExpect(status().isCreated());
        postJson("/api/v1/reports", member, Map.of("listingId", otherListing, "reason", "SPAM")).andExpect(status().isCreated());
        // The other person writes back, so the member has a message that is not theirs and a notice about it.
        postJson("/api/v1/conversations/" + conversation + "/messages", other, Map.of("body", "Yes, still available")).andExpect(status().isCreated());
        assertThat(listing).isNotBlank();
        return member;
    }

    // --- the door ------------------------------------------------------------------------------------------------------

    @Test
    void bothCallsNeedASignIn() throws Exception {
        call(get(EXPORT), null).andExpect(status().isUnauthorized());
        postJson(DELETE, null, Map.of("currentPassword", "x")).andExpect(status().isUnauthorized());
    }

    // --- the copy ------------------------------------------------------------------------------------------------------

    @Test
    void theCopyHoldsWhatIsKeptAboutThePersonAndNothingSecret() throws Exception {
        Member other = member("exportother");
        String othersListing = publishedListing(other);
        Member member = busyMember("exportbusy", other, othersListing);

        String body = call(get(EXPORT), member)
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("attachment")))
                .andExpect(header().string("Content-Disposition", containsString("resalemarket-my-data.json")))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.account.email").value(member.email()))
                .andExpect(jsonPath("$.account.displayName").value("exportbusy"))
                .andExpect(jsonPath("$.account.roles", hasItem("ROLE_USER")))
                .andExpect(jsonPath("$.account.termsVersion").value("2026-12-01"))
                .andExpect(jsonPath("$.ads.length()").value(1))
                .andExpect(jsonPath("$.ads[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.adPhotos.length()").value(1))
                .andExpect(jsonPath("$.savedAds[0].listingId").value(othersListing))
                .andExpect(jsonPath("$.conversations.length()").value(1))
                .andExpect(jsonPath("$.conversations[0].yourRole").value("BUYER"))
                .andExpect(jsonPath("$.messagesYouSent.length()").value(1))
                .andExpect(jsonPath("$.messagesYouSent[0].body").value("Is the exportbusy bargain still on?"))
                .andExpect(jsonPath("$.reportsYouFiled[0].reason").value("SPAM"))
                .andExpect(jsonPath("$.notifications").isArray())
                .andExpect(jsonPath("$.signIns.length()").value(1))
                .andExpect(jsonPath("$.twoStepSignIn.enabled").value(false))
                .andReturn().getResponse().getContentAsString();

        // The other person's words and details are theirs, and no secret is ever in the file.
        assertThat(body).doesNotContain("Yes, still available", other.email(), other.id());
        assertThat(body).doesNotContainIgnoringCase("passwordHash").doesNotContain("{bcrypt}").doesNotContain("secret_encrypted").doesNotContain("token_hash");
        // Times are ISO-8601 text, not driver objects.
        assertThat((String) JsonPath.read(body, "$.account.createdAt")).matches("\\d{4}-\\d{2}-\\d{2}T.*Z");
    }

    @Test
    void aFreshAccountGetsAnEmptyButCompleteCopy() throws Exception {
        Member member = member("exportfresh");

        call(get(EXPORT), member)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ads.length()").value(0))
                .andExpect(jsonPath("$.messagesYouSent.length()").value(0))
                .andExpect(jsonPath("$.notes.length()").value(4));
    }

    @Test
    void theCopyIsLimitedToAFewAnHour() throws Exception {
        Member member = member("exportlimit");

        for (int i = 0; i < 5; i++) {
            call(get(EXPORT), member).andExpect(status().isOk());
        }
        call(get(EXPORT), member).andExpect(status().isTooManyRequests());
    }

    // --- deleting ------------------------------------------------------------------------------------------------------

    @Test
    void deletingNeedsTheRightPasswordAndChangesNothingWithoutIt() throws Exception {
        Member member = member("deletewrong");

        delete(member, "not the password").andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("currentPassword"));
        postJson(DELETE, member, Map.of()).andExpect(status().isBadRequest());

        assertThat(count("SELECT count(*) FROM users WHERE id = ?::uuid AND status = 'ACTIVE'", member.id())).isEqualTo(1);
        call(get("/api/v1/users/me"), member).andExpect(status().isOk());
    }

    @Test
    void deletingRemovesWhatIdentifiesThePersonAndKeepsWhatBelongsToOthers() throws Exception {
        Member other = member("deleteother");
        String othersListing = publishedListing(other);
        Member member = busyMember("deletebusy", other, othersListing);
        String listing = jdbc.queryForObject("SELECT id::text FROM listings WHERE seller_id = ?::uuid", String.class, member.id());
        String storageKey = jdbc.queryForObject("SELECT storage_key FROM listing_images WHERE listing_id = ?::uuid", String.class, listing);
        String originalEmail = member.email();
        assertThat(count("SELECT count(*) FROM favorites WHERE user_id = ?::uuid", member.id())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM notifications WHERE user_id = ?::uuid", member.id())).isGreaterThan(0);

        delete(member, TestAccounts.PASSWORD).andExpect(status().isNoContent());

        // The account: closed, anonymised, and nobody can sign in with it.
        assertThat(jdbc.queryForMap("SELECT status, email FROM users WHERE id = ?::uuid", member.id()))
                .containsEntry("status", "DELETED")
                .containsEntry("email", "deleted-" + member.id() + "@deleted.invalid");
        assertThat(jdbc.queryForMap("SELECT display_name, phone, bio, show_phone FROM user_profiles WHERE user_id = ?::uuid", member.id()))
                .containsEntry("display_name", "Deleted member").containsEntry("phone", null).containsEntry("bio", null).containsEntry("show_phone", false);
        TestAccounts.login(mockMvc, json, originalEmail, TestAccounts.PASSWORD).andExpect(status().isUnauthorized());
        call(get("/api/v1/users/me"), member).andExpect(status().isUnauthorized());      // the old access token is refused at once
        call(get("/api/v1/users/" + member.id()), null).andExpect(status().isNotFound());

        // What belonged to the person alone is gone.
        assertThat(count("SELECT count(*) FROM refresh_tokens WHERE user_id = ?::uuid", member.id())).isZero();
        assertThat(count("SELECT count(*) FROM favorites WHERE user_id = ?::uuid", member.id())).isZero();
        assertThat(count("SELECT count(*) FROM notifications WHERE user_id = ?::uuid", member.id())).isZero();
        assertThat(count("SELECT count(*) FROM listing_images WHERE listing_id = ?::uuid", listing)).isZero();
        assertThatThrownBy(() -> storage.load(storageKey)).as("the photo file").isInstanceOf(com.resalemarket.common.storage.StorageObjectNotFoundException.class);

        // The ads are taken off for good, with their text.
        assertThat(jdbc.queryForMap("SELECT status, description FROM listings WHERE id = ?::uuid", listing))
                .containsEntry("status", "ARCHIVED").containsEntry("description", "");
        call(get("/api/v1/listings/" + listing), null).andExpect(status().isNotFound());

        // What belongs to the conversation with somebody else stays.
        assertThat(count("SELECT count(*) FROM messages WHERE sender_id = ?::uuid", member.id())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM listing_reports WHERE reporter_id = ?::uuid", member.id())).isEqualTo(1);
        // The other person is untouched.
        call(get("/api/v1/listings/" + othersListing), null).andExpect(status().isOk());
    }

    @Test
    void theAddressCanBeUsedAgainForANewAccount() throws Exception {
        Member member = member("deletereuse");
        String email = member.email();
        delete(member, TestAccounts.PASSWORD).andExpect(status().isNoContent());

        TestAccounts.register(mockMvc, json, email, TestAccounts.PASSWORD, "Back Again");

        var login = TestAccounts.signIn(mockMvc, json, email, TestAccounts.PASSWORD);
        assertThat(TestAccounts.userIdOf(login)).isNotEqualTo(member.id());
    }

    @Test
    void anAdministratorCannotDeleteTheirOwnAccountAndNothingChanges() throws Exception {
        Member administrator = adminMember("deleteadmin");

        delete(administrator, TestAccounts.PASSWORD).andExpect(status().isUnprocessableContent());

        assertThat(count("SELECT count(*) FROM users WHERE id = ?::uuid AND status = 'ACTIVE'", administrator.id())).isEqualTo(1);
        call(get("/api/v1/admin/users"), administrator).andExpect(status().isOk());
    }

    @Test
    void aDeletedAccountCannotDeleteAgainOrDownload() throws Exception {
        Member member = member("deletetwice");
        delete(member, TestAccounts.PASSWORD).andExpect(status().isNoContent());

        delete(member, TestAccounts.PASSWORD).andExpect(status().isUnauthorized());
        call(get(EXPORT), member).andExpect(status().isUnauthorized());
    }

    @Test
    void withTwoStepOnTheCodeIsNeededToo() throws Exception {
        Member member = member("deletetwostep");
        String setup = postJson("/api/v1/users/me/two-step/setup", member, Map.of("currentPassword", TestAccounts.PASSWORD)).andReturn().getResponse().getContentAsString();
        byte[] secret = com.resalemarket.auth.twostep.TwoStepTestSupport.decode(JsonPath.read(setup, "$.secret"));
        String code = com.resalemarket.auth.twostep.TwoStepTestSupport.currentCode(secret);
        postJson("/api/v1/users/me/two-step/enable", member, Map.of("code", code)).andExpect(status().isOk());

        delete(member, TestAccounts.PASSWORD).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("code"));
        assertThat(count("SELECT count(*) FROM users WHERE id = ?::uuid AND status = 'ACTIVE'", member.id())).isEqualTo(1);

        postJson(DELETE, member, Map.of("currentPassword", TestAccounts.PASSWORD, "code", com.resalemarket.auth.twostep.TwoStepTestSupport.nextCode(secret)))
                .andExpect(status().isNoContent());
        assertThat(count("SELECT count(*) FROM user_totp WHERE user_id = ?::uuid", member.id())).isZero();
        assertThat(UUID.fromString(member.id())).isNotNull();
    }

    @Test
    void theTermsAcceptedAtSignUpAreRecordedAndForgottenOnDeletion() throws Exception {
        Member member = member("termsrecord");

        assertThat(jdbc.queryForMap("SELECT terms_version, terms_accepted_at IS NOT NULL AS accepted FROM users WHERE id = ?::uuid", member.id()))
                .containsEntry("terms_version", "2026-12-01").containsEntry("accepted", true);
        delete(member, TestAccounts.PASSWORD).andExpect(status().isNoContent());
        assertThat(jdbc.queryForMap("SELECT terms_version, terms_accepted_at FROM users WHERE id = ?::uuid", member.id()))
                .containsEntry("terms_version", null).containsEntry("terms_accepted_at", null);
    }
}
