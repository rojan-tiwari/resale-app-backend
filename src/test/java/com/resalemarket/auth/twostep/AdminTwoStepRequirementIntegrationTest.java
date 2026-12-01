package com.resalemarket.auth.twostep;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.resalemarket.listing.ListingIntegrationSupportAccess;
import com.resalemarket.support.IntegrationTest;
import com.resalemarket.support.TestAccounts;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** With {@code app.auth.two-step.require-for-admins=true} (the production default) an administrator needs two-step sign-in before the area opens. */
@IntegrationTest
@TestPropertySource(properties = "app.auth.two-step.require-for-admins=true")
class AdminTwoStepRequirementIntegrationTest extends ListingIntegrationSupportAccess {

    private static final String USERS = "/api/v1/admin/users";

    @Test
    void anAdministratorWithoutTwoStepIsSentToSetItUpAndEverythingElseStillWorks() throws Exception {
        Member administrator = adminMember("reqadmin1");

        call(get(USERS), administrator).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("TWO_STEP_REQUIRED"));
        call(get("/api/v1/admin/dashboard"), administrator).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("TWO_STEP_REQUIRED"));
        call(get("/api/v1/users/me"), administrator).andExpect(status().isOk());
        call(get("/api/v1/users/me/two-step"), administrator).andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.required").value(true));
    }

    @Test
    void onceItIsOnTheAreaOpens() throws Exception {
        Member administrator = adminMember("reqadmin2");
        String body = postJson("/api/v1/users/me/two-step/setup", administrator, Map.of("currentPassword", TestAccounts.PASSWORD))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        byte[] secret = Base32.decode(JsonPath.read(body, "$.secret"));
        postJson("/api/v1/users/me/two-step/enable", administrator, Map.of("code", Totp.code(secret, Totp.stepAt(Instant.now()))))
                .andExpect(status().isOk());

        call(get(USERS), administrator).andExpect(status().isOk());
    }

    @Test
    void aMemberIsNotAskedForAnythingAndStillGetsTheOrdinaryRefusal() throws Exception {
        Member member = member("reqmember");

        call(get(USERS), member).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        call(get("/api/v1/users/me/two-step"), member).andExpect(jsonPath("$.required").value(false));
    }
}
