package com.resalemarket.dashboard;

import static com.resalemarket.listing.ListingRows.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.resalemarket.listing.ListingIntegrationSupportAccess;
import com.resalemarket.support.IntegrationTest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Both dashboards against PostgreSQL: the counts are real, belong to the right person, and the daily chart has no holes. */
@IntegrationTest
class DashboardApiIntegrationTest extends ListingIntegrationSupportAccess {

    private static final String MEMBER = "/api/v1/dashboard";
    private static final String ADMIN = "/api/v1/admin/dashboard";

    private int number(String json, String path) {
        return ((Number) JsonPath.read(json, path)).intValue();
    }

    private String admin(Member administrator) throws Exception {
        return call(get(ADMIN), administrator).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    // --- the member's dashboard ------------------------------------------------------------------------------------------

    @Test
    void theMembersDashboardNeedsASignIn() throws Exception {
        call(get(MEMBER), null).andExpect(status().isUnauthorized());
    }

    @Test
    void anEmptyMemberSeesZerosAndNothingIsCached() throws Exception {
        call(get(MEMBER), member("dbempty"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.listings.total").value(0))
                .andExpect(jsonPath("$.listings.active").value(0))
                .andExpect(jsonPath("$.totalViews").value(0))
                .andExpect(jsonPath("$.favouritesReceived").value(0))
                .andExpect(jsonPath("$.savedByMe").value(0))
                .andExpect(jsonPath("$.unreadMessages").value(0))
                .andExpect(jsonPath("$.unreadConversations").value(0))
                .andExpect(jsonPath("$.unreadNotifications").value(0))
                .andExpect(jsonPath("$.recentListings", hasSize(0)));
    }

    @Test
    void theMembersListingsAreCountedByStatusAndTheirViewsAddedUpWithoutTheArchivedOnes() throws Exception {
        Member seller = member("dbseller1");
        rowsFor(seller).insert(row().title("Live one").views(10));
        rowsFor(seller).insert(row().title("Live two").views(5));
        rowsFor(seller).insert(row().title("Reserved").status("RESERVED").views(3));
        rowsFor(seller).insert(row().title("Sold").status("SOLD").views(20));
        rowsFor(seller).insert(row().title("Draft").status("DRAFT"));
        rowsFor(seller).insert(row().title("Waiting").status("PENDING_REVIEW"));
        rowsFor(seller).insert(row().title("Rejected").status("REJECTED"));
        rowsFor(seller).insert(row().title("Archived").status("ARCHIVED").views(1000));
        Member other = member("dbother1");
        rowsFor(other).insert(row().title("Somebody else's").views(999));

        call(get(MEMBER), seller)
                .andExpect(jsonPath("$.listings.active").value(2))
                .andExpect(jsonPath("$.listings.reserved").value(1))
                .andExpect(jsonPath("$.listings.sold").value(1))
                .andExpect(jsonPath("$.listings.draft").value(1))
                .andExpect(jsonPath("$.listings.pendingReview").value(1))
                .andExpect(jsonPath("$.listings.rejected").value(1))
                .andExpect(jsonPath("$.listings.archived").value(1))
                .andExpect(jsonPath("$.listings.total").value(8))
                .andExpect(jsonPath("$.totalViews").value(38));
    }

    @Test
    void theRecentListingsAreTheFiveNewestWithoutTheArchivedOnes() throws Exception {
        Member seller = member("dbseller2");
        for (int i = 1; i <= 7; i++) {
            UUID listing = rowsFor(seller).insert(row().title("Ad " + i));
            jdbc.update("UPDATE listings SET created_at = now() - make_interval(mins => ?) WHERE id = ?", (8 - i) * 10, listing);
        }
        UUID archived = rowsFor(seller).insert(row().title("Archived newest").status("ARCHIVED"));
        jdbc.update("UPDATE listings SET created_at = now() WHERE id = ?", archived);

        call(get(MEMBER), seller)
                .andExpect(jsonPath("$.recentListings", hasSize(5)))
                .andExpect(jsonPath("$.recentListings[0].title").value("Ad 7"))
                .andExpect(jsonPath("$.recentListings[4].title").value("Ad 3"))
                .andExpect(jsonPath("$.recentListings[0].category.name").value("Mobiles & Tablets"));
    }

    @Test
    void favouritesReceivedCountsOnlyOtherPeoplesSavesOfLiveListings() throws Exception {
        Member seller = member("dbseller3");
        Member fan = member("dbfan");
        Member secondFan = member("dbfan2");
        UUID live = rowsFor(seller).insert(row().title("Popular"));
        UUID reserved = rowsFor(seller).insert(row().title("Popular reserved").status("RESERVED"));
        UUID sold = rowsFor(seller).insert(row().title("Popular but sold").status("SOLD"));
        for (UUID listing : List.of(live, reserved, sold)) {
            postJson("/api/v1/favorites/" + listing, fan, Map.of()).andReturn();
        }
        call(post("/api/v1/favorites/" + live), secondFan).andExpect(status().isCreated());
        jdbc.update("INSERT INTO favorites (user_id, listing_id) VALUES (?::uuid, ?) ON CONFLICT DO NOTHING", fan.id(), sold);

        call(get(MEMBER), seller).andExpect(jsonPath("$.favouritesReceived").value(3));   // live x2 (two fans) + reserved x1; the sold one is not counted
        call(get(MEMBER), fan).andExpect(jsonPath("$.savedByMe").value(3)).andExpect(jsonPath("$.favouritesReceived").value(0));
        call(get(MEMBER), secondFan).andExpect(jsonPath("$.savedByMe").value(1));
    }

    @Test
    void whatTheMemberHasNotReadIsTheMessagesAndTheNotifications() throws Exception {
        Member seller = member("dbseller4");
        Member buyer = member("dbbuyer");
        UUID listing = rowsFor(seller).insert(row().title("Chatty ad"));
        String conversation = JsonPath.read(
                postJson("/api/v1/conversations", buyer, Map.of("listingId", listing.toString())).andReturn().getResponse().getContentAsString(), "$.id");
        postJson("/api/v1/conversations/" + conversation + "/messages", buyer, Map.of("body", "Is it available?")).andExpect(status().isCreated());
        postJson("/api/v1/conversations/" + conversation + "/messages", buyer, Map.of("body", "And the price?")).andExpect(status().isCreated());

        call(get(MEMBER), seller)
                .andExpect(jsonPath("$.unreadMessages").value(2))
                .andExpect(jsonPath("$.unreadConversations").value(1))
                .andExpect(jsonPath("$.unreadNotifications").value(1));
        call(get(MEMBER), buyer).andExpect(jsonPath("$.unreadMessages").value(0)).andExpect(jsonPath("$.unreadNotifications").value(0));
    }

    // --- the administrator's dashboard -------------------------------------------------------------------------------------

    @Test
    void onlyAdministratorsSeeTheMarketplaceOverview() throws Exception {
        call(get(ADMIN), null).andExpect(status().isUnauthorized());
        call(get(ADMIN), member("dbnotadmin")).andExpect(status().isForbidden());
    }

    @Test
    void theOverviewMovesByExactlyWhatHappened() throws Exception {
        Member administrator = adminMember("dbadmin1");
        String before = admin(administrator);

        Member seller = member("dbseller5");
        Member reporter = member("dbreporter");
        rowsFor(seller).insert(row().title("Live a"));
        rowsFor(seller).insert(row().title("Live b").status("RESERVED"));
        rowsFor(seller).insert(row().title("Waiting").status("PENDING_REVIEW"));
        rowsFor(seller).insert(row().title("Sold").status("SOLD"));
        rowsFor(seller).insert(row().title("Rejected").status("REJECTED"));
        UUID reported = rowsFor(seller).insert(row().title("Reported"));
        postJson("/api/v1/reports", reporter, Map.of("listingId", reported.toString(), "reason", "SPAM")).andExpect(status().isCreated());
        jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?::uuid", reporter.id());
        String after = admin(administrator);

        assertThat(number(after, "$.users.total") - number(before, "$.users.total")).isEqualTo(2);        // seller + reporter
        assertThat(number(after, "$.users.suspended") - number(before, "$.users.suspended")).isEqualTo(1);
        assertThat(number(after, "$.users.joinedLast7Days") - number(before, "$.users.joinedLast7Days")).isEqualTo(2);
        assertThat(number(after, "$.listings.total") - number(before, "$.listings.total")).isEqualTo(6);
        assertThat(number(after, "$.listings.live") - number(before, "$.listings.live")).isEqualTo(3);     // a, b (reserved), reported
        assertThat(number(after, "$.listings.pendingReview") - number(before, "$.listings.pendingReview")).isEqualTo(1);
        assertThat(number(after, "$.listings.sold") - number(before, "$.listings.sold")).isEqualTo(1);
        assertThat(number(after, "$.listings.rejected") - number(before, "$.listings.rejected")).isEqualTo(1);
        assertThat(number(after, "$.listings.createdLast7Days") - number(before, "$.listings.createdLast7Days")).isEqualTo(6);
        assertThat(number(after, "$.reports.open") - number(before, "$.reports.open")).isEqualTo(1);
        assertThat(number(after, "$.users.administrators")).isGreaterThanOrEqualTo(1);
        assertThat((String) JsonPath.read(after, "$.generatedAt")).isNotBlank();
    }

    @Test
    void theMessageFiguresCountConversationsAndRecentMessages() throws Exception {
        Member administrator = adminMember("dbadmin2");
        String before = admin(administrator);
        Member seller = member("dbseller6");
        Member buyer = member("dbbuyer2");
        UUID listing = rowsFor(seller).insert(row().title("Chat ad"));
        String conversation = JsonPath.read(
                postJson("/api/v1/conversations", buyer, Map.of("listingId", listing.toString())).andReturn().getResponse().getContentAsString(), "$.id");
        postJson("/api/v1/conversations/" + conversation + "/messages", buyer, Map.of("body", "One")).andExpect(status().isCreated());
        postJson("/api/v1/conversations/" + conversation + "/messages", seller, Map.of("body", "Two")).andExpect(status().isCreated());
        // a message older than a week is not "recent"
        jdbc.update("INSERT INTO messages (conversation_id, sender_id, body, created_at) VALUES (?::uuid, ?::uuid, 'Old', now() - interval '10 days')", conversation, buyer.id());

        String after = admin(administrator);

        assertThat(number(after, "$.messaging.conversations") - number(before, "$.messaging.conversations")).isEqualTo(1);
        assertThat(number(after, "$.messaging.messagesLast7Days") - number(before, "$.messaging.messagesLast7Days")).isEqualTo(2);
    }

    @Test
    void theTopCategoriesAreRankedByLiveListings() throws Exception {
        Member administrator = adminMember("dbadmin3");
        Member seller = member("dbseller7");
        for (int i = 0; i < 3; i++) {
            rowsFor(seller).insert(row().title("Sofa " + i).category("furniture", "sofas-chairs"));
        }
        rowsFor(seller).insert(row().title("Archived sofa").category("furniture", "sofas-chairs").status("ARCHIVED"));

        String overview = admin(administrator);
        List<Map<String, Object>> top = JsonPath.read(overview, "$.topCategories");

        assertThat(top).hasSizeLessThanOrEqualTo(5);
        assertThat(top).isSortedAccordingTo((a, b) -> Integer.compare(((Number) b.get("liveListings")).intValue(), ((Number) a.get("liveListings")).intValue()));
        assertThat(top).allSatisfy(category -> assertThat((String) category.get("name")).isNotBlank().isNotEqualTo("Unknown"));
        assertThat(top).extracting(c -> c.get("name")).contains("Furniture");
    }

    @Test
    void theDailyChartsHaveFourteenNepalDaysWithZerosWhereNothingHappened() throws Exception {
        Member administrator = adminMember("dbadmin4");
        String before = admin(administrator);
        Member seller = member("dbseller8");
        UUID today = rowsFor(seller).insert(row().title("Posted today"));
        UUID threeDaysAgo = rowsFor(seller).insert(row().title("Posted three days ago"));
        jdbc.update("UPDATE listings SET created_at = now() - interval '3 days' WHERE id = ?", threeDaysAgo);
        String after = admin(administrator);

        List<Map<String, Object>> listings = JsonPath.read(after, "$.listingsByDay");
        List<Map<String, Object>> signups = JsonPath.read(after, "$.signupsByDay");
        LocalDate nepalToday = LocalDate.now(ZoneId.of("Asia/Kathmandu"));
        assertThat(listings).hasSize(14);
        assertThat(signups).hasSize(14);
        assertThat(listings.getFirst().get("date")).isEqualTo(nepalToday.minusDays(13).toString());
        assertThat(listings.getLast().get("date")).isEqualTo(nepalToday.toString());
        List<Map<String, Object>> listingsBefore = JsonPath.read(before, "$.listingsByDay");
        assertThat(count(listings, nepalToday) - count(listingsBefore, nepalToday)).as("the one posted today").isEqualTo(1);
        assertThat(count(listings, nepalToday.minusDays(3)) - count(listingsBefore, nepalToday.minusDays(3))).as("the one posted three days ago").isEqualTo(1);
        long dayTotal = listings.stream().mapToLong(day -> ((Number) day.get("count")).longValue()).sum();
        long weekTotal = JsonPath.<Integer>read(after, "$.listings.createdLast7Days");
        assertThat(dayTotal).isGreaterThanOrEqualTo(weekTotal);   // fourteen days hold at least what the last seven hold
        assertThat(today).isNotNull();
    }

    private static long count(List<Map<String, Object>> days, LocalDate date) {
        return days.stream().filter(day -> day.get("date").equals(date.toString())).mapToLong(day -> ((Number) day.get("count")).longValue()).sum();
    }

    @Test
    void theLatestAdministrativeActionsAreOnTheOverviewNewestFirst() throws Exception {
        Member administrator = adminMember("dbadmin5");
        Member seller = member("dbseller9");
        UUID first = rowsFor(seller).insert(row().title("First removed"));
        UUID second = rowsFor(seller).insert(row().title("Second removed"));
        setStatus(administrator, first.toString(), "REJECTED", "Not allowed").andExpect(status().isOk());
        setStatus(administrator, second.toString(), "REJECTED", "Not allowed either").andExpect(status().isOk());

        call(get(ADMIN), administrator)
                .andExpect(jsonPath("$.recentActivity[0].action").value("LISTING_REJECTED"))
                .andExpect(jsonPath("$.recentActivity[0].targetId").value(second.toString()))
                .andExpect(jsonPath("$.recentActivity[1].targetId").value(first.toString()))
                .andExpect(jsonPath("$.recentActivity[0].actorEmail").value(administrator.email()));
    }
}
