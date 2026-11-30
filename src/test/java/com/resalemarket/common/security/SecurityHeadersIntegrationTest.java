package com.resalemarket.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.resalemarket.listing.ListingIntegrationSupportAccess;
import com.resalemarket.support.IntegrationTest;
import com.resalemarket.support.TestImages;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** The protection every answer carries, whoever asks and whatever the answer is. */
@IntegrationTest
class SecurityHeadersIntegrationTest extends ListingIntegrationSupportAccess {

    private static final String CSP = "default-src 'none'; frame-ancestors 'none'";

    private void carriesTheStandardProtection(ResultActions result) throws Exception {
        result.andExpect(header().string("Content-Security-Policy", CSP))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Permissions-Policy", containsString("camera=()")))
                .andExpect(header().string("Permissions-Policy", containsString("geolocation=()")));
    }

    @Test
    void aPublicAnswerCarriesTheProtection() throws Exception {
        carriesTheStandardProtection(call(get("/api/v1/categories"), null).andExpect(status().isOk()));
    }

    @Test
    void anAnswerForASignedInMemberCarriesItToo() throws Exception {
        carriesTheStandardProtection(call(get("/api/v1/users/me"), member("headersmember")).andExpect(status().isOk()));
    }

    @Test
    void anErrorCarriesItToo() throws Exception {
        carriesTheStandardProtection(call(get("/api/v1/users/me"), null).andExpect(status().isUnauthorized()));
        carriesTheStandardProtection(call(get("/api/v1/listings/" + UUID.randomUUID()), null).andExpect(status().isNotFound()));
        carriesTheStandardProtection(call(get("/api/v1/admin/audit-logs"), member("headersmember2")).andExpect(status().isForbidden()));
    }

    @Test
    void theBrowserIsToldToUseHttpsOnlyOnAnHttpsAnswer() throws Exception {
        call(get("/api/v1/categories"), null).andExpect(header().doesNotExist("Strict-Transport-Security"));

        call(get("/api/v1/categories").secure(true), null)
                .andExpect(header().string("Strict-Transport-Security", containsString("max-age=31536000")))
                .andExpect(header().string("Strict-Transport-Security", containsString("includeSubDomains")));
    }

    @Test
    void aPhotoKeepsItsOwnStricterPolicyAndHasNoSecondOne() throws Exception {
        Member seller = member("headersseller");
        String listing = createDraft(seller);
        uploadImages(seller, listing, jpeg("a.jpg")).andExpect(status().isCreated());
        String detail = call(get("/api/v1/listings/" + listing), seller).andReturn().getResponse().getContentAsString();
        String url = com.jayway.jsonpath.JsonPath.read(detail, "$.images[0].url");

        var response = mockMvc.perform(get(url)).andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", "default-src 'none'; sandbox"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Security-Policy", not(containsString("frame-ancestors"))))
                .andReturn().getResponse();
        assertThat(response.getHeaders("Content-Security-Policy")).hasSize(1);
        assertThat(TestImages.jpeg(1, 1)).isNotEmpty();
    }
}
