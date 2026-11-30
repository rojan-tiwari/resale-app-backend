package com.resalemarket.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.resalemarket.listing.ListingIntegrationSupportAccess;
import com.resalemarket.support.IntegrationTest;
import com.resalemarket.support.TestAccounts;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** User management end to end against PostgreSQL: who may do it, what a suspension really stops, and what it leaves on the trail. */
@IntegrationTest
class AdminUserApiIntegrationTest extends ListingIntegrationSupportAccess {

    private static final String USERS = "/api/v1/admin/users";

    private org.springframework.test.web.servlet.ResultActions suspend(Member by, String userId, String reason) throws Exception {
        return postJson(USERS + "/" + userId + "/suspend", by, Map.of("reason", reason));
    }

    private org.springframework.test.web.servlet.ResultActions reactivate(Member by, String userId) throws Exception {
        return call(post(USERS + "/" + userId + "/reactivate"), by);
    }

    private int auditRows(String action, String targetId) {
        return jdbc.queryForObject("SELECT count(*) FROM admin_audit_logs WHERE action = ? AND target_id = ?", Integer.class, action, targetId);
    }

    // --- the door ------------------------------------------------------------------------------------------------------

    @Test
    void onlyAdministratorsMayUseIt() throws Exception {
        Member member = member("umember");
        String id = member.id();

        call(get(USERS), null).andExpect(status().isUnauthorized());
        call(get(USERS), member).andExpect(status().isForbidden());
        call(get(USERS + "/" + id), member).andExpect(status().isForbidden());
        suspend(member, id, "x").andExpect(status().isForbidden());
        reactivate(member, id).andExpect(status().isForbidden());
        suspend(null, id, "x").andExpect(status().isUnauthorized());
        assertThat(statusOf(id)).isEqualTo("ACTIVE");
    }

    // --- the list ------------------------------------------------------------------------------------------------------

    @Test
    void theListShowsAccountsNewestFirstWithoutAnySecretAndWithListingCounts() throws Exception {
        Member administrator = adminMember("uadmin1");
        Member seller = member("ulistseller");
        rowsFor(seller).insert(com.resalemarket.listing.ListingRows.row().title("Live one"));
        rowsFor(seller).insert(com.resalemarket.listing.ListingRows.row().title("Sold one").status("SOLD"));

        call(get(USERS + "?query=ulistseller"), administrator)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].email").value(seller.email()))
                .andExpect(jsonPath("$.content[0].displayName").value("ulistseller"))
                .andExpect(jsonPath("$.content[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.content[0].roles[0]").value("ROLE_USER"))
                .andExpect(jsonPath("$.content[0].liveListings").value(1))
                .andExpect(jsonPath("$.content[0].totalListings").value(2))
                .andExpect(jsonPath("$.content[0].passwordHash").doesNotExist())
                .andExpect(jsonPath("$.content[0].password").doesNotExist());
        String raw = call(get(USERS + "?query=ulistseller"), administrator).andReturn().getResponse().getContentAsString();
        assertThat(raw).doesNotContain("bcrypt");
    }

    @Test
    void theFiltersFindByNameAddressIdStatusAndRole() throws Exception {
        Member administrator = adminMember("uadmin2");
        Member sita = member("SitaFindable");
        Member ram = member("RamFindable");
        jdbc.update("UPDATE users SET status = 'SUSPENDED', suspended_at = now(), suspension_reason = 'Spam' WHERE id = ?::uuid", ram.id());

        call(get(USERS + "?query=findable"), administrator).andExpect(jsonPath("$.totalElements").value(2));
        call(get(USERS + "?query=SITAFIND"), administrator).andExpect(jsonPath("$.totalElements").value(1)).andExpect(jsonPath("$.content[0].id").value(sita.id()));
        call(get(USERS + "?query=" + ram.id()), administrator).andExpect(jsonPath("$.content[0].email").value(ram.email().toLowerCase()));
        call(get(USERS + "?query=findable&status=SUSPENDED"), administrator).andExpect(jsonPath("$.content", hasSize(1))).andExpect(jsonPath("$.content[0].id").value(ram.id()));
        call(get(USERS + "?query=uadmin2&role=ADMINISTRATORS"), administrator).andExpect(jsonPath("$.content", hasSize(1)));
        call(get(USERS + "?query=uadmin2&role=MEMBERS_ONLY"), administrator).andExpect(jsonPath("$.content", hasSize(0)));
        call(get(USERS + "?query=findable&role=MEMBERS_ONLY"), administrator).andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test
    void aSearchForWildcardCharactersFindsOnlyThoseCharacters() throws Exception {
        Member administrator = adminMember("uadmin3");
        member("plainname");

        call(get(USERS + "?query=%25"), administrator).andExpect(jsonPath("$.totalElements").value(0));
        call(get(USERS + "?query=_"), administrator).andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void pagingKeepsANewestFirstOrderAndASortFromTheCallerIsIgnored() throws Exception {
        Member administrator = adminMember("uadmin4");
        Member first = member("pagea");
        Member second = member("pageb");
        Member third = member("pagec");

        call(get(USERS + "?query=page&size=2&page=0&sort=email,asc"), administrator)
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.content[0].id").value(third.id()))
                .andExpect(jsonPath("$.content[1].id").value(second.id()));
        call(get(USERS + "?query=page&size=2&page=1"), administrator).andExpect(jsonPath("$.content[0].id").value(first.id()));
    }

    @Test
    void aFilterValueThatIsNotKnownIsABadRequest() throws Exception {
        Member administrator = adminMember("uadmin5");

        call(get(USERS + "?status=BANNED"), administrator).andExpect(status().isBadRequest());
        call(get(USERS + "?role=SUPERUSER"), administrator).andExpect(status().isBadRequest());
    }

    @Test
    void oneAccountIsShownWhateverItsStandingAndAnUnknownIdIsNotFound() throws Exception {
        Member administrator = adminMember("uadmin6");
        Member member = member("uone");
        jdbc.update("UPDATE users SET status = 'DELETED' WHERE id = ?::uuid", member.id());

        call(get(USERS + "/" + member.id()), administrator).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DELETED"));
        call(get(USERS + "/" + UUID.randomUUID()), administrator).andExpect(status().isNotFound());
        call(get(USERS + "/not-an-id"), administrator).andExpect(status().isBadRequest());
    }

    // --- suspending ----------------------------------------------------------------------------------------------------

    @Test
    void suspendingStopsTheAccountAtEveryDoorAndIsOnTheTrail() throws Exception {
        Member administrator = adminMember("uadmin7");
        Member seller = member("ususpended");
        String listing = publishedListing(seller);
        Member buyer = member("ubuyer");
        MvcResult login = TestAccounts.signIn(mockMvc, json, seller.email(), TestAccounts.PASSWORD);
        String refreshToken = TestAccounts.refreshTokenOf(login);
        call(get("/api/v1/listings/" + listing), null).andExpect(status().isOk());

        suspend(administrator, seller.id(), "  Repeated scam listings  ")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUSPENDED"))
                .andExpect(jsonPath("$.suspensionReason").value("Repeated scam listings"))
                .andExpect(jsonPath("$.suspendedAt").isNotEmpty())
                .andExpect(jsonPath("$.liveListings").value(1));

        // cannot sign in (and is told why only after the right password), cannot refresh, cannot act with the token they still hold
        TestAccounts.login(mockMvc, json, seller.email(), TestAccounts.PASSWORD).andExpect(status().isForbidden());
        TestAccounts.refresh(mockMvc, refreshToken).andExpect(status().isUnauthorized());
        call(get("/api/v1/users/me"), seller).andExpect(status().isUnauthorized());
        // the public no longer sees them or their ads
        call(get("/api/v1/listings/" + listing), null).andExpect(status().isNotFound());
        call(get("/api/v1/users/" + seller.id()), null).andExpect(status().isNotFound());
        call(get("/api/v1/listings?q=iPhone"), null).andExpect(jsonPath("$.content[*].id", not(org.hamcrest.Matchers.hasItem(listing))));
        assertThat(sessionsStillOpen(seller.id())).isZero();
        // the audit trail says who, what, why, and from where
        Map<String, Object> entry = jdbc.queryForMap(
                "SELECT actor_id::text AS actor, actor_email, target_type, details->>'reason' AS reason, ip_address FROM admin_audit_logs "
                        + "WHERE action = 'USER_SUSPENDED' AND target_id = ?", seller.id());
        assertThat(entry.get("actor")).isEqualTo(administrator.id());
        assertThat(entry.get("actor_email")).isEqualTo(administrator.email());
        assertThat(entry.get("target_type")).isEqualTo("USER");
        assertThat(entry.get("reason")).isEqualTo("Repeated scam listings");
        assertThat(entry.get("ip_address")).isNotNull();
        assertThat(buyer).isNotNull();
    }

    @Test
    void aSuspensionNeedsAReasonAndAnUnknownAccountIsNotFound() throws Exception {
        Member administrator = adminMember("uadmin8");
        Member member = member("unoreason");

        postJson(USERS + "/" + member.id() + "/suspend", administrator, Map.of("reason", "   ")).andExpect(status().isBadRequest());
        postJson(USERS + "/" + member.id() + "/suspend", administrator, Map.of()).andExpect(status().isBadRequest());
        postJson(USERS + "/" + member.id() + "/suspend", administrator, Map.of("reason", "x".repeat(501))).andExpect(status().isBadRequest());
        suspend(administrator, UUID.randomUUID().toString(), "Because").andExpect(status().isNotFound());

        assertThat(statusOf(member.id())).isEqualTo("ACTIVE");
        assertThat(auditRows("USER_SUSPENDED", member.id())).isZero();
    }

    @Test
    void anAdministratorCannotSuspendThemselvesNorAnotherAdministrator() throws Exception {
        Member first = adminMember("uadmin9");
        Member second = adminMember("uadmin10");

        suspend(first, first.id(), "Oops").andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("BUSINESS_RULE_VIOLATION"));
        suspend(first, second.id(), "Disagreement").andExpect(status().isUnprocessableContent());

        assertThat(statusOf(first.id())).isEqualTo("ACTIVE");
        assertThat(statusOf(second.id())).isEqualTo("ACTIVE");
    }

    @Test
    void suspendingTwiceIsAConflictAndAdeletedAccountIsRefused() throws Exception {
        Member administrator = adminMember("uadmin11");
        Member member = member("utwice");
        Member gone = member("udeleted");
        jdbc.update("UPDATE users SET status = 'DELETED' WHERE id = ?::uuid", gone.id());

        suspend(administrator, member.id(), "First").andExpect(status().isOk());
        suspend(administrator, member.id(), "Second").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONFLICT"));
        suspend(administrator, gone.id(), "Too late").andExpect(status().isUnprocessableContent());

        assertThat(auditRows("USER_SUSPENDED", member.id())).as("only the real suspension is on the trail").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT suspension_reason FROM users WHERE id = ?::uuid", String.class, member.id())).isEqualTo("First");
    }

    @Test
    void twoAdministratorsSuspendingTogetherMakeOneSuspensionAndOneConflict() throws Exception {
        Member first = adminMember("uadmin12");
        Member second = adminMember("uadmin13");
        Member member = member("urace");

        var pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (Member by : List.of(first, second)) {
                results.add(pool.submit(() -> suspend(by, member.id(), "At the same moment").andReturn().getResponse().getStatus()));
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get());
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(auditRows("USER_SUSPENDED", member.id())).isEqualTo(1);
    }

    // --- reactivating --------------------------------------------------------------------------------------------------

    @Test
    void reactivatingLetsThePersonInAgainAndBringsTheirAdsBack() throws Exception {
        Member administrator = adminMember("uadmin14");
        Member seller = member("ureactivated");
        String listing = publishedListing(seller);
        suspend(administrator, seller.id(), "Spam").andExpect(status().isOk());
        call(get("/api/v1/listings/" + listing), null).andExpect(status().isNotFound());

        reactivate(administrator, seller.id())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.suspensionReason").doesNotExist())
                .andExpect(jsonPath("$.suspendedAt").doesNotExist());

        TestAccounts.signIn(mockMvc, json, seller.email(), TestAccounts.PASSWORD);
        call(get("/api/v1/listings/" + listing), null).andExpect(status().isOk());
        assertThat(auditRows("USER_REACTIVATED", seller.id())).isEqualTo(1);
    }

    @Test
    void onlyASuspendedAccountCanBeReactivated() throws Exception {
        Member administrator = adminMember("uadmin15");
        Member active = member("uactive");
        Member gone = member("uremoved");
        jdbc.update("UPDATE users SET status = 'DELETED' WHERE id = ?::uuid", gone.id());

        reactivate(administrator, active.id()).andExpect(status().isConflict());
        reactivate(administrator, gone.id()).andExpect(status().isUnprocessableContent());
        reactivate(administrator, UUID.randomUUID().toString()).andExpect(status().isNotFound());

        assertThat(auditRows("USER_REACTIVATED", active.id())).isZero();
    }

    // --- helpers -------------------------------------------------------------------------------------------------------

    private String statusOf(String userId) {
        return jdbc.queryForObject("SELECT status FROM users WHERE id = ?::uuid", String.class, userId);
    }

    private int sessionsStillOpen(String userId) {
        return jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id = ?::uuid AND revoked_at IS NULL", Integer.class, userId);
    }
}
