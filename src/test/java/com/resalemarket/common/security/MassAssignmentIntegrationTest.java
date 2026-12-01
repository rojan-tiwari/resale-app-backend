package com.resalemarket.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.resalemarket.listing.ListingIntegrationSupportAccess;
import com.resalemarket.support.IntegrationTest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/**
 * A client can send any JSON it likes. Fields the contract does not have are ignored and never bound, so nobody can grant themselves a role,
 * reactivate or verify an account, take over someone else's ad, feature an ad or fake its views by adding fields to a request.
 */
@IntegrationTest
class MassAssignmentIntegrationTest extends ListingIntegrationSupportAccess {

    /** The domain whose accounts the shared test cleanup removes after every test. */
    private static final String TEST_DOMAIN = "listing-itest.example";

    @Test
    void aRegistrationThatAsksForTheAdministratorRoleCreatesAnOrdinaryMember() throws Exception {
        String email = "massassign@" + TEST_DOMAIN;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("password", "correct horse battery");
        body.put("displayName", "Mass Assign");
        body.put("acceptTerms", true);
        body.put("roles", List.of("ROLE_ADMIN"));
        body.put("status", "SUSPENDED");
        body.put("emailVerified", true);
        body.put("id", UUID.randomUUID().toString());

        mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andExpect(status().isCreated());

        assertThat(jdbc.queryForList(
                "SELECT r.name FROM users u JOIN user_roles ur ON ur.user_id = u.id JOIN roles r ON r.id = ur.role_id WHERE u.email = ?",
                String.class, email)).containsExactly("ROLE_USER");
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE email = ?", String.class, email)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT email_verified FROM users WHERE email = ?", Boolean.class, email)).isFalse();
    }

    @Test
    void aProfileUpdateCannotChangeTheRolesTheAddressOrTheStatus() throws Exception {
        Member member = member("massprofile");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("displayName", "Renamed");
        body.put("roles", List.of("ROLE_ADMIN"));
        body.put("email", "someone-else@" + TEST_DOMAIN);
        body.put("status", "DELETED");

        call(put("/api/v1/users/me").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)), member)
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT email FROM users WHERE id = ?::uuid", String.class, member.id())).isEqualTo(member.email());
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?::uuid", String.class, member.id())).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForList("SELECT r.name FROM user_roles ur JOIN roles r ON r.id = ur.role_id WHERE ur.user_id = ?::uuid",
                String.class, member.id())).containsExactly("ROLE_USER");
    }

    @Test
    void aNewAdCannotChooseItsOwnerItsStatusItsPromotionOrItsViews() throws Exception {
        Member seller = member("massseller");
        Member victim = member("massvictim");
        Map<String, Object> body = listingBody();
        body.put("sellerId", victim.id());
        body.put("status", "ACTIVE");
        body.put("isFeatured", true);
        body.put("featured", true);
        body.put("viewCount", 99999);

        String listing = createDraft(seller, body);

        assertThat(jdbc.queryForObject("SELECT seller_id::text FROM listings WHERE id = ?::uuid", String.class, listing)).isEqualTo(seller.id());
        assertThat(statusInDatabase(listing)).isEqualTo("DRAFT");
        assertThat(jdbc.queryForObject("SELECT is_featured FROM listings WHERE id = ?::uuid", Boolean.class, listing)).isFalse();
        assertThat(jdbc.queryForObject("SELECT view_count FROM listings WHERE id = ?::uuid", Long.class, listing)).isZero();
    }
}
