package com.resalemarket.auth.twostep;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.resalemarket.listing.ListingIntegrationSupportAccess;
import com.resalemarket.support.IntegrationTest;
import com.resalemarket.support.TestAccounts;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** Two-step sign-in end to end against PostgreSQL: setting it up, signing in with it, and every way of getting it wrong. */
@IntegrationTest
class TwoStepApiIntegrationTest extends ListingIntegrationSupportAccess {

    private static final String BASE = "/api/v1/users/me/two-step";
    private static final String LOGIN_TWO_STEP = "/api/v1/auth/login/two-step";

    private record Enrolled(byte[] secret, List<String> recoveryCodes, long enrolledStep) {
    }

    private static long now() {
        return Totp.stepAt(Instant.now());
    }

    private ResultActions setup(Member who, String password) throws Exception {
        return postJson(BASE + "/setup", who, Map.of("currentPassword", password));
    }

    private ResultActions enable(Member who, String code) throws Exception {
        return postJson(BASE + "/enable", who, Map.of("code", code));
    }

    private Enrolled enrol(Member who) throws Exception {
        String body = setup(who, TestAccounts.PASSWORD).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        byte[] secret = Base32.decode(JsonPath.read(body, "$.secret"));
        long step = now();
        String codes = enable(who, Totp.code(secret, step)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> recovery = JsonPath.read(codes, "$.recoveryCodes");
        return new Enrolled(secret, recovery, step);
    }

    /** The first step of a sign-in: the password. */
    private MvcResult password(Member who) throws Exception {
        return TestAccounts.login(mockMvc, json, who.email(), TestAccounts.PASSWORD).andReturn();
    }

    private String challengeOf(MvcResult login) throws Exception {
        return JsonPath.read(login.getResponse().getContentAsString(), "$.challenge");
    }

    private ResultActions secondStep(String challenge, String code) throws Exception {
        return mockMvc.perform(post(LOGIN_TWO_STEP).contentType("application/json").content(json.writeValueAsString(Map.of("challenge", challenge, "code", code))));
    }

    // --- the door ------------------------------------------------------------------------------------------------------

    @Test
    void everyCallNeedsASignIn() throws Exception {
        call(get(BASE), null).andExpect(status().isUnauthorized());
        postJson(BASE + "/setup", null, Map.of("currentPassword", "x")).andExpect(status().isUnauthorized());
        postJson(BASE + "/enable", null, Map.of("code", "123456")).andExpect(status().isUnauthorized());
        postJson(BASE + "/disable", null, Map.of("currentPassword", "x", "code", "123456")).andExpect(status().isUnauthorized());
        postJson(BASE + "/recovery-codes", null, Map.of("currentPassword", "x", "code", "123456")).andExpect(status().isUnauthorized());
    }

    @Test
    void itStartsOffAndNeverCaches() throws Exception {
        Member member = member("tsoff");

        call(get(BASE), member)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.recoveryCodesLeft").value(0))
                .andExpect(jsonPath("$.required").value(false));
    }

    // --- setting it up -------------------------------------------------------------------------------------------------

    @Test
    void settingUpNeedsThePasswordAndGivesAKeyAndALink() throws Exception {
        Member member = member("tssetup");

        setup(member, "not the password").andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("currentPassword"));
        postJson(BASE + "/setup", member, Map.of()).andExpect(status().isBadRequest());

        setup(member, TestAccounts.PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.secret").value(matchesPattern("[A-Z2-7]{32}")))
                .andExpect(jsonPath("$.otpauthUri").value(matchesPattern(
                        "otpauth://totp/ResaleMarket:tssetup%40.+\\?secret=[A-Z2-7]{32}&issuer=ResaleMarket&algorithm=SHA1&digits=6&period=30")));
    }

    @Test
    void theSecretIsNotStoredInTheClear() throws Exception {
        Member member = member("tsvault");
        String secret = JsonPath.read(setup(member, TestAccounts.PASSWORD).andReturn().getResponse().getContentAsString(), "$.secret");

        String stored = jdbc.queryForObject("SELECT secret_encrypted FROM user_totp WHERE user_id = ?::uuid", String.class, member.id());

        assertThat(stored).isNotBlank().doesNotContain(secret);
    }

    @Test
    void aSetupThatWasNeverConfirmedProtectsNothingAndStartingAgainReplacesTheSecret() throws Exception {
        Member member = member("tspending");
        String first = JsonPath.read(setup(member, TestAccounts.PASSWORD).andReturn().getResponse().getContentAsString(), "$.secret");
        String second = JsonPath.read(setup(member, TestAccounts.PASSWORD).andReturn().getResponse().getContentAsString(), "$.secret");

        assertThat(second).isNotEqualTo(first);
        call(get(BASE), member).andExpect(jsonPath("$.enabled").value(false));
        // Signing in is still the password alone: a half-finished setup can never lock the owner out.
        assertThat(password(member).getResponse().getStatus()).isEqualTo(200);
        assertThat(password(member).getResponse().getContentAsString()).contains("accessToken").doesNotContain("twoStepRequired");
    }

    @Test
    void turningItOnNeedsARightCodeAndAStartedSetup() throws Exception {
        Member member = member("tsenable");

        enable(member, "123456").andExpect(status().isUnprocessableContent());          // nothing started

        String body = setup(member, TestAccounts.PASSWORD).andReturn().getResponse().getContentAsString();
        byte[] secret = Base32.decode(JsonPath.read(body, "$.secret"));
        String right = Totp.code(secret, now());
        String wrong = right.equals("000000") ? "000001" : "000000";

        enable(member, wrong).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("code"));
        enable(member, "abc").andExpect(status().isBadRequest());
        call(get(BASE), member).andExpect(jsonPath("$.enabled").value(false));

        enable(member, right)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.recoveryCodes", hasSize(10)))
                .andExpect(jsonPath("$.recoveryCodes[0]").value(matchesPattern("[A-Z2-7]{5}-[A-Z2-7]{5}")));
        call(get(BASE), member).andExpect(jsonPath("$.enabled").value(true)).andExpect(jsonPath("$.recoveryCodesLeft").value(10));

        enable(member, right).andExpect(status().isConflict());                         // already on
        setup(member, TestAccounts.PASSWORD).andExpect(status().isConflict());
    }

    @Test
    void recoveryCodesAreStoredOnlyAsHashes() throws Exception {
        Member member = member("tshash");
        Enrolled enrolled = enrol(member);

        List<String> stored = jdbc.queryForList("SELECT code_hash FROM user_recovery_codes WHERE user_id = ?::uuid", String.class, member.id());

        assertThat(stored).hasSize(10).allMatch(hash -> hash.matches("[0-9a-f]{64}"));
        enrolled.recoveryCodes().forEach(code -> assertThat(stored).doesNotContain(code).doesNotContain(code.replace("-", "")));
    }

    // --- signing in ----------------------------------------------------------------------------------------------------

    @Test
    void withTwoStepOnThePasswordAloneGivesNoSessionOnlyAChallenge() throws Exception {
        Member member = member("tschallenge");
        enrol(member);

        MvcResult login = password(member);

        assertThat(login.getResponse().getStatus()).isEqualTo(200);
        assertThat(login.getResponse().getHeader("Set-Cookie")).as("no refresh cookie before the code").isNull();
        assertThat(login.getResponse().getContentAsString()).doesNotContain("accessToken");
        assertThat((Boolean) JsonPath.read(login.getResponse().getContentAsString(), "$.twoStepRequired")).isTrue();
        assertThat((Integer) JsonPath.read(login.getResponse().getContentAsString(), "$.expiresIn")).isEqualTo(300);
        assertThat(login.getResponse().getHeader("Cache-Control")).contains("no-store");
    }

    @Test
    void aRightCodeSignsInAndACodeWorksOnlyOnce() throws Exception {
        Member member = member("tsjourney");
        Enrolled enrolled = enrol(member);
        String challenge = challengeOf(password(member));

        // The code of the step the setup used is already spent; the next step's code is fresh and inside the allowed window.
        secondStep(challenge, Totp.code(enrolled.secret(), enrolled.enrolledStep())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("code"));
        String fresh = Totp.code(enrolled.secret(), enrolled.enrolledStep() + 1);

        MvcResult signedIn = secondStep(challenge, fresh)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.user.id").value(member.id()))
                .andReturn();
        assertThat(signedIn.getResponse().getHeader("Set-Cookie")).startsWith("refresh_token=");
        call(get("/api/v1/users/me"), callerWith(TestAccounts.bearer(signedIn))).andExpect(status().isOk());

        // The very same code again, even with a new challenge, is a replay.
        secondStep(challengeOf(password(member)), fresh).andExpect(status().isBadRequest());
    }

    @Test
    void theSameCodeSentTwiceAtTheSameInstantSignsInExactlyOnce() throws Exception {
        Member member = member("tsrace");
        Enrolled enrolled = enrol(member);
        String code = Totp.code(enrolled.secret(), enrolled.enrolledStep() + 1);
        String first = challengeOf(password(member));
        String second = challengeOf(password(member));

        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
            for (String challenge : List.of(first, second)) {
                results.add(pool.submit(() -> secondStep(challenge, code).andReturn().getResponse().getStatus()));
            }
            List<Integer> statuses = new java.util.ArrayList<>();
            for (var result : results) {
                statuses.add(result.get());
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 400);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aRecoveryCodeSignsInOnceInAnyCaseAndSpacing() throws Exception {
        Member member = member("tsrecover");
        Enrolled enrolled = enrol(member);
        String code = enrolled.recoveryCodes().get(0);

        secondStep(challengeOf(password(member)), code.toLowerCase().replace("-", " ")).andExpect(status().isOk());
        secondStep(challengeOf(password(member)), code).andExpect(status().isBadRequest());     // used
        secondStep(challengeOf(password(member)), enrolled.recoveryCodes().get(1)).andExpect(status().isOk());

        call(get(BASE), member).andExpect(jsonPath("$.recoveryCodesLeft").value(8));
    }

    @Test
    void aForgedOrMissingChallengeIsRefusedAndAnAccessTokenIsNotAChallenge() throws Exception {
        Member member = member("tsforged");
        Enrolled enrolled = enrol(member);
        String code = Totp.code(enrolled.secret(), enrolled.enrolledStep() + 1);

        secondStep("forged.challenge", code).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
        secondStep(member.authorization().replace("Bearer ", ""), code).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
        mockMvc.perform(post(LOGIN_TWO_STEP).contentType("application/json").content("{}")).andExpect(status().isBadRequest());
    }

    @Test
    void theChallengeIsNeverAcceptedAsAnAccessToken() throws Exception {
        Member member = member("tsnotbearer");
        enrol(member);
        String challenge = challengeOf(password(member));

        call(get("/api/v1/users/me"), callerWith("Bearer " + challenge)).andExpect(status().isUnauthorized());
        call(get(BASE), callerWith("Bearer " + challenge)).andExpect(status().isUnauthorized());
    }

    @Test
    void wrongCodesCountTowardsTheSameLockOutAsWrongPasswords() throws Exception {
        Member member = member("tslockout");
        Enrolled enrolled = enrol(member);
        String challenge = challengeOf(password(member));
        String right = Totp.code(enrolled.secret(), enrolled.enrolledStep() + 1);
        String wrong = right.equals("000000") ? "000001" : "000000";

        for (int attempt = 1; attempt <= 5; attempt++) {
            secondStep(challenge, wrong).andExpect(status().isBadRequest());
        }

        // Five wrong codes in a row: the account is locked, so even the right code is refused now, and so is the password.
        secondStep(challenge, right).andExpect(status().isForbidden());
        TestAccounts.login(mockMvc, json, member.email(), TestAccounts.PASSWORD).andExpect(status().isForbidden());
    }

    @Test
    void aSuspendedAccountCannotCompleteTheSecondStep() throws Exception {
        Member administrator = adminMember("tsadminsuspend");
        Member member = member("tssuspended");
        Enrolled enrolled = enrol(member);
        String challenge = challengeOf(password(member));
        postJson("/api/v1/admin/users/" + member.id() + "/suspend", administrator, Map.of("reason", "For the test")).andExpect(status().isOk());

        secondStep(challenge, Totp.code(enrolled.secret(), enrolled.enrolledStep() + 1)).andExpect(status().isUnauthorized());
    }

    // --- changing the settings -----------------------------------------------------------------------------------------

    @Test
    void turningItOffNeedsThePasswordAndACurrentCodeSoAStolenTokenIsNotEnough() throws Exception {
        Member member = member("tsdisable");
        Enrolled enrolled = enrol(member);
        String code = Totp.code(enrolled.secret(), enrolled.enrolledStep() + 1);

        postJson(BASE + "/disable", member, Map.of("currentPassword", "not the password", "code", code))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("currentPassword"));
        postJson(BASE + "/disable", member, Map.of("currentPassword", TestAccounts.PASSWORD, "code", "000000"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("code"));
        call(get(BASE), member).andExpect(jsonPath("$.enabled").value(true));

        postJson(BASE + "/disable", member, Map.of("currentPassword", TestAccounts.PASSWORD, "code", code)).andExpect(status().isNoContent());

        call(get(BASE), member).andExpect(jsonPath("$.enabled").value(false));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_recovery_codes WHERE user_id = ?::uuid", Integer.class, member.id())).isZero();
        assertThat(password(member).getResponse().getContentAsString()).contains("accessToken");
        postJson(BASE + "/disable", member, Map.of("currentPassword", TestAccounts.PASSWORD, "code", code)).andExpect(status().isConflict());
    }

    @Test
    void aLostPhoneCanTurnItOffWithARecoveryCode() throws Exception {
        Member member = member("tslostphone");
        Enrolled enrolled = enrol(member);

        postJson(BASE + "/disable", member, Map.of("currentPassword", TestAccounts.PASSWORD, "code", enrolled.recoveryCodes().get(3)))
                .andExpect(status().isNoContent());

        call(get(BASE), member).andExpect(jsonPath("$.enabled").value(false));
    }

    @Test
    void newRecoveryCodesReplaceTheOldOnes() throws Exception {
        Member member = member("tsregenerate");
        Enrolled enrolled = enrol(member);
        String code = Totp.code(enrolled.secret(), enrolled.enrolledStep() + 1);

        String body = postJson(BASE + "/recovery-codes", member, Map.of("currentPassword", TestAccounts.PASSWORD, "code", code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recoveryCodes", hasSize(10)))
                .andReturn().getResponse().getContentAsString();
        List<String> fresh = JsonPath.read(body, "$.recoveryCodes");

        assertThat(fresh).doesNotContainAnyElementsOf(enrolled.recoveryCodes());
        secondStep(challengeOf(password(member)), enrolled.recoveryCodes().get(0)).andExpect(status().isBadRequest());
        secondStep(challengeOf(password(member)), fresh.get(0)).andExpect(status().isOk());
    }

    @Test
    void recoveryCodesCannotBeMadeWithoutTwoStep() throws Exception {
        Member member = member("tsnothing");

        postJson(BASE + "/recovery-codes", member, Map.of("currentPassword", TestAccounts.PASSWORD, "code", "123456")).andExpect(status().isConflict());
        postJson(BASE + "/disable", member, Map.of("currentPassword", TestAccounts.PASSWORD, "code", "123456")).andExpect(status().isConflict());
    }

    // --- an administrator helping somebody who lost everything ----------------------------------------------------------

    @Test
    void anAdministratorCanResetTwoStepForSomebodyWhoLostBothPhoneAndCodes() throws Exception {
        Member administrator = adminMember("tsadmin");
        Member member = member("tsreset");
        enrol(member);
        String url = "/api/v1/admin/users/" + member.id() + "/reset-two-step";

        call(post(url), member).andExpect(status().isForbidden());
        call(post(url), administrator).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(member.id()));

        assertThat(password(member).getResponse().getContentAsString()).contains("accessToken");
        call(get(BASE), member).andExpect(jsonPath("$.enabled").value(false));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_logs WHERE action = 'USER_TWO_STEP_RESET' AND target_id = ?", Integer.class, member.id())).isEqualTo(1);

        call(post(url), administrator).andExpect(status().isConflict());                         // nothing left to reset
        call(post("/api/v1/admin/users/" + UUID.randomUUID() + "/reset-two-step"), administrator).andExpect(status().isNotFound());
        call(post("/api/v1/admin/users/" + administrator.id() + "/reset-two-step"), administrator).andExpect(status().isUnprocessableContent());
    }

    @Test
    void theAdministratorsListSaysWhoUsesTwoStep() throws Exception {
        Member administrator = adminMember("tsadminlist");
        Member with = member("tslistwith");
        Member without = member("tslistwithout");
        enrol(with);

        call(get("/api/v1/admin/users/" + with.id()), administrator).andExpect(jsonPath("$.twoStepEnabled").value(true));
        call(get("/api/v1/admin/users/" + without.id()), administrator).andExpect(jsonPath("$.twoStepEnabled").value(false));
        call(get("/api/v1/admin/users?query=tslist"), administrator)
                .andExpect(jsonPath("$.content[?(@.id == '" + with.id() + "')].twoStepEnabled").value(hasItem(true)))
                .andExpect(jsonPath("$.content[?(@.id == '" + without.id() + "')].twoStepEnabled").value(hasItem(false)));
    }

    @Test
    void theProtectionGoesWhenTheAccountDoes() throws Exception {
        Member member = member("tscascade");
        enrol(member);

        jdbc.update("DELETE FROM users WHERE id = ?::uuid", member.id());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_totp WHERE user_id = ?::uuid", Integer.class, member.id())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_recovery_codes WHERE user_id = ?::uuid", Integer.class, member.id())).isZero();
    }

    @Test
    void nothingInTheAnswersGivesTheSecretAwayTwice() throws Exception {
        Member member = member("tsonce");
        enrol(member);

        // After the setup the secret and the recovery codes are never shown again.
        String status = call(get(BASE), member).andReturn().getResponse().getContentAsString();
        assertThat(status).doesNotContain("secret", "recoveryCodes\"", "otpauth");
        call(get(BASE), member).andExpect(jsonPath("$.*", hasItem(true)));
    }
}
