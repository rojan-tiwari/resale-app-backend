package com.resalemarket.journey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.resalemarket.listing.ListingIntegrationSupportAccess;
import com.resalemarket.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/**
 * The whole marketplace in one story, through the real HTTP layer and a real PostgreSQL: a seller registers, signs in and posts an ad with
 * a photo; a visitor finds it; a buyer saves it and asks about it; the seller is told, answers and sells it; the ad then disappears from
 * the shop window; and an administrator sees all of it in the figures. Each step is covered in detail by the tests of its own module: this one
 * proves they work <em>together</em>, so a change in one place that breaks the story is caught even when every module's own tests still pass.
 */
@IntegrationTest
class MarketplaceJourneyIntegrationTest extends ListingIntegrationSupportAccess {

    @Test
    void aSellerPostsAnAdABuyerAsksAboutItAndTheSellerSellsIt() throws Exception {
        // 1. Registration and sign-in
        Member seller = member("journeyseller");
        Member buyer = member("journeybuyer");
        call(get("/api/v1/users/me"), seller).andExpect(status().isOk()).andExpect(jsonPath("$.email").value(seller.email()));

        // 2. The seller writes the ad: it starts as a draft, nobody else can see it, and it cannot go live without a photo
        String listing = createDraft(seller);
        assertThat(statusInDatabase(listing)).isEqualTo("DRAFT");
        call(get(LISTINGS_PATH + listing), null).andExpect(status().isNotFound());
        call(get(LISTINGS_PATH + listing), buyer).andExpect(status().isNotFound());
        setStatus(seller, listing, "ACTIVE").andExpect(status().is4xxClientError());

        // 3. A photo, then publishing
        addPhotos(seller, listing, 1);
        setStatus(seller, listing, "ACTIVE").andExpect(status().isOk());
        assertThat(statusInDatabase(listing)).isEqualTo("ACTIVE");

        // 4. A visitor with no account sees the ad and its photo, and finds it by searching and by its category
        String detail = call(get(LISTINGS_PATH + listing), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("iPhone 13, 128 GB, with box"))
                .andExpect(jsonPath("$.seller.id").value(seller.id()))
                .andReturn().getResponse().getContentAsString();
        String photo = JsonPath.read(detail, "$.images[0].url");
        mockMvc.perform(get(photo)).andExpect(status().isOk());
        assertThat(idsOf(search("q=iPhone+13+with+box"))).contains(listing);
        assertThat(idsOf(search("categoryId=" + categoryOf(listing)))).contains(listing);

        // 5. The buyer saves it, and opens a conversation with the seller
        call(post("/api/v1/favorites/" + listing), buyer).andExpect(status().is2xxSuccessful());
        call(get("/api/v1/favorites/ids"), buyer).andExpect(status().isOk()).andExpect(jsonPath("$[0]").value(listing));
        String conversation = JsonPath.read(
                postJson("/api/v1/conversations", buyer, Map.of("listingId", listing)).andExpect(status().is2xxSuccessful())
                        .andReturn().getResponse().getContentAsString(), "$.id");
        postJson("/api/v1/conversations/" + conversation + "/messages", buyer, Map.of("body", "Hello, is it still available?"))
                .andExpect(status().isCreated());

        // 6. The seller is told, in the header counters and in the notifications; the buyer is not
        call(get("/api/v1/conversations/unread-count"), seller).andExpect(status().isOk()).andExpect(jsonPath("$.unreadMessages").value(1));
        call(get("/api/v1/conversations/unread-count"), buyer).andExpect(jsonPath("$.unreadMessages").value(0));
        call(get("/api/v1/notifications/unread-count"), seller).andExpect(jsonPath("$.unread").value(1));
        call(get("/api/v1/dashboard"), seller).andExpect(status().isOk())
                .andExpect(jsonPath("$.listings.active").value(1))
                .andExpect(jsonPath("$.unreadMessages").value(1))
                .andExpect(jsonPath("$.favouritesReceived").value(1));

        // 7. A stranger cannot read the conversation; the seller reads it, answers, and the counters go back to zero
        call(get("/api/v1/conversations/" + conversation), member("journeystranger")).andExpect(status().isNotFound());
        call(get("/api/v1/conversations/" + conversation + "/messages"), seller).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].body").value("Hello, is it still available?"));
        call(patch("/api/v1/conversations/" + conversation + "/read"), seller).andExpect(status().isOk());
        postJson("/api/v1/conversations/" + conversation + "/messages", seller, Map.of("body", "Yes. Come and see it in Baneshwor."))
                .andExpect(status().isCreated());
        call(get("/api/v1/conversations/unread-count"), seller).andExpect(jsonPath("$.unreadMessages").value(0));
        call(get("/api/v1/conversations/unread-count"), buyer).andExpect(jsonPath("$.unreadMessages").value(1));
        call(get("/api/v1/notifications/unread-count"), seller).andExpect(jsonPath("$.unread").value(0));

        // 8. Only the seller can sell it; the buyer can see the ad, and is told plainly that it is not theirs to change (403, as the contract says)
        setStatus(buyer, listing, "SOLD").andExpect(status().isForbidden());
        assertThat(statusInDatabase(listing)).isEqualTo("ACTIVE");
        setStatus(seller, listing, "RESERVED").andExpect(status().isOk());
        setStatus(seller, listing, "SOLD").andExpect(status().isOk());

        // 9. A sold ad is gone from the shop window and from search, but the seller keeps it in "my ads" and the conversation stays readable
        call(get(LISTINGS_PATH + listing), null).andExpect(status().isNotFound());
        assertThat(idsOf(search("q=iPhone+13+with+box"))).doesNotContain(listing);
        call(get("/api/v1/listings/mine?status=SOLD"), seller).andExpect(status().isOk()).andExpect(jsonPath("$.content[0].id").value(listing));
        call(get("/api/v1/conversations/" + conversation + "/messages"), buyer).andExpect(status().isOk());
        call(get("/api/v1/dashboard"), seller).andExpect(jsonPath("$.listings.sold").value(1)).andExpect(jsonPath("$.listings.active").value(0));
    }

    @Test
    void anAdTheAdministratorTakesDownLeavesTheShopWindowAndTheSellerIsTold() throws Exception {
        Member seller = member("journeyseller2");
        Member reporter = member("journeyreporter");
        Member moderator = adminMember("journeymoderator");
        String listing = publishedListing(seller);
        call(get(LISTINGS_PATH + listing), null).andExpect(status().isOk());

        // A member reports the ad; only an administrator can see the queue and decide
        String report = JsonPath.read(
                postJson("/api/v1/reports", reporter, Map.of("listingId", listing, "reason", "SCAM_FRAUD", "description", "Asks for money before showing it."))
                        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        call(get("/api/v1/admin/reports"), reporter).andExpect(status().isForbidden());
        call(get("/api/v1/admin/reports"), null).andExpect(status().isUnauthorized());
        call(get("/api/v1/admin/reports?status=OPEN"), moderator).andExpect(status().isOk());

        // The administrator resolves it and takes the ad down: it leaves the shop window, the seller is told, and the trail records who did it
        call(patch("/api/v1/admin/reports/" + report).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("status", "RESOLVED", "removeListing", true, "note", "Confirmed: a scam."))), moderator)
                .andExpect(status().isOk());
        call(get(LISTINGS_PATH + listing), null).andExpect(status().isNotFound());
        assertThat(idsOf(search("q=iPhone+13+with+box"))).doesNotContain(listing);
        call(get("/api/v1/notifications/unread-count"), seller).andExpect(jsonPath("$.unread").value(1));
        Integer audited = jdbc.queryForObject(
                "SELECT count(*) FROM admin_audit_logs WHERE actor_email = ? AND target_id = ?", Integer.class, moderator.email(), report);
        assertThat(audited).isGreaterThanOrEqualTo(1);
    }

    private static final String LISTINGS_PATH = "/api/v1/listings/";

    /** MockMvc does not read a plus sign as a space (a browser's query string does): the address is given as it travels. */
    private org.springframework.test.web.servlet.ResultActions search(String query) throws Exception {
        return call(get(java.net.URI.create("/api/v1/listings?" + query.replace("+", "%20"))), null);
    }

    private List<String> idsOf(org.springframework.test.web.servlet.ResultActions search) throws Exception {
        String body = search.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.content[*].id");
    }

    private Integer categoryOf(String listing) {
        return jdbc.queryForObject("SELECT category_id FROM listings WHERE id = ?::uuid", Integer.class, listing);
    }
}
