package com.resalemarket.system;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.resalemarket.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
class LegalApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void whoRunsTheSiteAndWhichTermsApplyIsPublicAndBrieflyCacheable() throws Exception {
        mockMvc.perform(get("/api/v1/system/legal"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operatorName").value("ResaleMarket"))
                .andExpect(jsonPath("$.termsVersion").value("2026-12-01"))
                .andExpect(jsonPath("$.contactEmail").value(""))
                .andExpect(header().string("Cache-Control", containsString("max-age=300")));
    }
}
