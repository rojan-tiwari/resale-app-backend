package com.resalemarket.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.springframework.test.web.servlet.ResultActions;

/** Giving and taking the administrator role: who may do it, what takes effect at once, and that the last administrator cannot be lost. */
@IntegrationTest
class AdminRolesApiIntegrationTest extends ListingIntegrationSupportAccess {

    private static final String USERS = "/api/v1/admin/users";

    private ResultActions grant(Member by, String userId) throws Exception {
        return call(post(USERS + "/" + userId + "/grant-admin"), by);
    }

    private ResultActions revoke(Member by, String userId) throws Exception {
        return call(post(USERS + "/" + userId + "/revoke-admin"), by);
    }

    private int auditRows(String action, String targetId) {
        return jdbc.queryForObject("SELECT count(*) FROM admin_audit_logs WHERE action = ? AND target_id = ?", Integer.class, action, targetId);
    }

    private int administratorsAmong(String... ids) {
        int count = 0;
        for (String id : ids) {
            count += jdbc.queryForObject(
                    "SELECT count(*) FROM user_roles ur JOIN roles r ON r.id = ur.role_id WHERE ur.user_id = ?::uuid AND r.name = 'ROLE_ADMIN'",
                    Integer.class, id);
        }
        return count;
    }

    // --- the door ------------------------------------------------------------------------------------------------------

    @Test
    void onlyAdministratorsMayGiveOrTakeTheRole() throws Exception {
        Member member = member("rolemember1");
        Member other = member("rolemember2");

        grant(null, other.id()).andExpect(status().isUnauthorized());
        revoke(null, other.id()).andExpect(status().isUnauthorized());
        grant(member, other.id()).andExpect(status().isForbidden());
        grant(member, member.id()).andExpect(status().isForbidden());     // nobody promotes themselves
        revoke(member, other.id()).andExpect(status().isForbidden());
        assertThat(administratorsAmong(member.id(), other.id())).isZero();
    }

    // --- granting ------------------------------------------------------------------------------------------------------

    @Test
    void grantingMakesAMemberAnAdministratorAndLeavesATrail() throws Exception {
        Member administrator = adminMember("roleadmin1");
        Member member = member("rolepromoted");

        grant(administrator, member.id())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(member.id()))
                .andExpect(jsonPath("$.roles", containsInAnyOrder("ROLE_USER", "ROLE_ADMIN")));

        assertThat(administratorsAmong(member.id())).isEqualTo(1);
        assertThat(auditRows("USER_ADMIN_GRANTED", member.id())).isEqualTo(1);

        // The new administrator signs in again and the area is theirs.
        var login = TestAccounts.signIn(mockMvc, json, member.email(), TestAccounts.PASSWORD);
        call(get(USERS), callerWith(TestAccounts.bearer(login))).andExpect(status().isOk());
    }

    @Test
    void theOldTokenOfAPromotedMemberStillCarriesNoRoleSoTheAreaStaysClosedUntilTheyRenewIt() throws Exception {
        Member administrator = adminMember("roleadmin2");
        Member member = member("rolepromoted2");

        grant(administrator, member.id()).andExpect(status().isOk());

        call(get(USERS), member).andExpect(status().isForbidden());   // the token was issued before the promotion
    }

    @Test
    void grantingTwiceASuspendedAccountAndAnUnknownAccountAreRefused() throws Exception {
        Member administrator = adminMember("roleadmin3");
        Member member = member("rolerefused");
        Member suspended = member("rolesuspended");
        suspendAccount(administrator, suspended);

        grant(administrator, member.id()).andExpect(status().isOk());
        grant(administrator, member.id()).andExpect(status().isConflict());
        grant(administrator, suspended.id()).andExpect(status().isUnprocessableContent());
        grant(administrator, UUID.randomUUID().toString()).andExpect(status().isNotFound());

        assertThat(auditRows("USER_ADMIN_GRANTED", member.id())).as("only the real grant is on the trail").isEqualTo(1);
        assertThat(auditRows("USER_ADMIN_GRANTED", suspended.id())).isZero();
        assertThat(administratorsAmong(suspended.id())).isZero();
    }

    private void suspendAccount(Member administrator, Member who) throws Exception {
        postJson(USERS + "/" + who.id() + "/suspend", administrator, Map.of("reason", "For the test")).andExpect(status().isOk());
    }

    // --- revoking ------------------------------------------------------------------------------------------------------

    @Test
    void revokingTakesEffectOnTheVeryNextRequestEvenWithTheOldToken() throws Exception {
        Member first = adminMember("roleadmin4");
        Member second = adminMember("roleadmin5");
        call(get(USERS), second).andExpect(status().isOk());

        revoke(first, second.id())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles", containsInAnyOrder("ROLE_USER")));

        // The token still says ROLE_ADMIN and has 15 minutes left, yet the area refuses it, while the account itself is untouched.
        call(get(USERS), second).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        call(get("/api/v1/users/me"), second).andExpect(status().isOk());
        assertThat(administratorsAmong(second.id())).isZero();
        assertThat(auditRows("USER_ADMIN_REVOKED", second.id())).isEqualTo(1);
        call(get(USERS), first).andExpect(status().isOk());
    }

    @Test
    void youCannotRemoveYourOwnRoleANonAdministratorOrAnUnknownAccount() throws Exception {
        Member administrator = adminMember("roleadmin6");
        Member member = member("rolenotadmin");

        revoke(administrator, administrator.id()).andExpect(status().isUnprocessableContent());
        revoke(administrator, member.id()).andExpect(status().isConflict());
        revoke(administrator, UUID.randomUUID().toString()).andExpect(status().isNotFound());

        assertThat(administratorsAmong(administrator.id())).as("still an administrator").isEqualTo(1);
        assertThat(auditRows("USER_ADMIN_REVOKED", administrator.id())).isZero();
        call(get(USERS), administrator).andExpect(status().isOk());
    }

    @Test
    void twoAdministratorsRemovingEachOtherAtTheSameMomentCannotLeaveNone() throws Exception {
        Member first = adminMember("roleadmin7");
        Member second = adminMember("roleadmin8");

        var pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 6; round++) {
                List<Future<Integer>> results = new ArrayList<>();
                results.add(pool.submit(() -> revoke(first, second.id()).andReturn().getResponse().getStatus()));
                results.add(pool.submit(() -> revoke(second, first.id()).andReturn().getResponse().getStatus()));
                List<Integer> statuses = new ArrayList<>();
                for (Future<Integer> result : results) {
                    statuses.add(result.get());
                }

                assertThat(statuses).as("round %d", round).containsExactlyInAnyOrder(200, 403);
                assertThat(administratorsAmong(first.id(), second.id())).as("round %d: one administrator is left", round).isEqualTo(1);

                // Put the removed one back for the next round.
                jdbc.update(
                        "INSERT INTO user_roles (user_id, role_id) SELECT u.id, r.id FROM users u, roles r "
                                + "WHERE u.id IN (?::uuid, ?::uuid) AND r.name = 'ROLE_ADMIN' ON CONFLICT DO NOTHING",
                        first.id(), second.id());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // --- the area reads the role afresh ---------------------------------------------------------------------------------

    @Test
    void aTokenWithTheRoleForAnAccountThatNeverHeldItIsTurnedAwayByTheArea() throws Exception {
        Member member = member("rolefaketoken");
        // A validly signed token that claims ROLE_ADMIN for an ordinary member: the signature is good, the database says no.
        Member claimed = callerWith("Bearer " + com.resalemarket.support.TestTokens.valid(encoder, member.id(), "ROLE_USER", "ROLE_ADMIN"));

        call(get(USERS), claimed).andExpect(status().isForbidden());
        call(get("/api/v1/admin/dashboard"), claimed).andExpect(status().isForbidden());
    }
}
