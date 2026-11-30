package com.resalemarket.notification;

import static com.resalemarket.listing.ListingRows.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.resalemarket.listing.ListingIntegrationSupportAccess;
import com.resalemarket.support.IntegrationTest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** Notifications end to end against PostgreSQL: whose they are, reading and marking, and the one-notice-per-conversation rule. */
@IntegrationTest
class NotificationApiIntegrationTest extends ListingIntegrationSupportAccess {

    private static final String NOTIFICATIONS = "/api/v1/notifications";
    private static final String CONVERSATIONS = "/api/v1/conversations";

    /** Inserts a notification for a member, {@code minutesAgo} minutes old, and returns its id. */
    private UUID notice(Member owner, String title, int minutesAgo, boolean read) {
        OffsetDateTime created = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(minutesAgo);
        return jdbc.queryForObject(
                "INSERT INTO notifications (user_id, type, title, body, reference_type, reference_id, read_at, created_at) "
                        + "VALUES (?::uuid, 'LISTING_APPROVED', ?, 'It is live.', 'LISTING', ?, ?, ?) RETURNING id",
                UUID.class, owner.id(), title, UUID.randomUUID(), read ? created.plusSeconds(5) : null, created);
    }

    private int countFor(Member owner) {
        return jdbc.queryForObject("SELECT count(*) FROM notifications WHERE user_id = ?::uuid", Integer.class, owner.id());
    }

    // --- who may use it ------------------------------------------------------------------------------------------------

    @Test
    void everythingNeedsASignIn() throws Exception {
        UUID id = UUID.randomUUID();

        call(get(NOTIFICATIONS), null).andExpect(status().isUnauthorized());
        call(get(NOTIFICATIONS + "/unread-count"), null).andExpect(status().isUnauthorized());
        call(patch(NOTIFICATIONS + "/" + id + "/read"), null).andExpect(status().isUnauthorized());
        call(post(NOTIFICATIONS + "/read-all"), null).andExpect(status().isUnauthorized());
        call(delete(NOTIFICATIONS + "/" + id), null).andExpect(status().isUnauthorized());
    }

    // --- the list ------------------------------------------------------------------------------------------------------

    @Test
    void aMemberSeesOnlyTheirOwnNewestFirstAndNothingIsCached() throws Exception {
        Member anna = member("notifyanna");
        Member ben = member("notifyben");
        notice(anna, "Oldest", 30, false);
        notice(anna, "Newest", 1, false);
        notice(anna, "Middle", 10, true);
        notice(ben, "Bens", 5, false);

        call(get(NOTIFICATIONS), anna)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[*].title", contains("Newest", "Middle", "Oldest")))
                .andExpect(jsonPath("$.content[0].read").value(false))
                .andExpect(jsonPath("$.content[1].read").value(true))
                .andExpect(jsonPath("$.content[1].readAt").isNotEmpty())
                .andExpect(jsonPath("$.content[0].type").value("LISTING_APPROVED"))
                .andExpect(jsonPath("$.content[0].referenceType").value("LISTING"))
                .andExpect(jsonPath("$.content[0].referenceId").isNotEmpty());
        call(get(NOTIFICATIONS), ben).andExpect(jsonPath("$.content", hasSize(1))).andExpect(jsonPath("$.content[0].title").value("Bens"));
    }

    @Test
    void theUnreadFilterAndPagingWork() throws Exception {
        Member anna = member("notifyanna2");
        for (int i = 0; i < 5; i++) {
            notice(anna, "Unread " + i, i + 1, false);
        }
        notice(anna, "Read one", 20, true);

        call(get(NOTIFICATIONS + "?unread=true&size=2&page=0"), anna)
                .andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.content[*].title", contains("Unread 0", "Unread 1")));
        call(get(NOTIFICATIONS + "?unread=true&size=2&page=2"), anna)
                .andExpect(jsonPath("$.content[*].title", contains("Unread 4")))
                .andExpect(jsonPath("$.last").value(true));
        call(get(NOTIFICATIONS + "?size=100"), anna).andExpect(jsonPath("$.totalElements").value(6));
    }

    @Test
    void aSortFromTheCallerIsIgnored() throws Exception {
        Member anna = member("notifyanna3");
        notice(anna, "A first title", 30, false);
        notice(anna, "Z latest title", 1, false);

        call(get(NOTIFICATIONS + "?sort=title,asc"), anna)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].title").value("Z latest title"));
    }

    @Test
    void anEmptyListIsAnEmptyPage() throws Exception {
        call(get(NOTIFICATIONS), member("notifynone"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", empty()))
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void theUnreadCountIsTheNumberOnTheBell() throws Exception {
        Member anna = member("notifycount");
        notice(anna, "One", 3, false);
        notice(anna, "Two", 2, false);
        notice(anna, "Three", 1, true);
        notice(member("notifycount2"), "Not hers", 1, false);

        call(get(NOTIFICATIONS + "/unread-count"), anna)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.unread").value(2));
    }

    // --- marking as read -----------------------------------------------------------------------------------------------

    @Test
    void markingOneAsReadKeepsTheFirstTimeWhenRepeated() throws Exception {
        Member anna = member("notifymark");
        UUID id = notice(anna, "Mark me", 3, false);

        String first = call(patch(NOTIFICATIONS + "/" + id + "/read"), anna)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.read").value(true))
                .andReturn().getResponse().getContentAsString();
        String second = call(patch(NOTIFICATIONS + "/" + id + "/read"), anna).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat((String) JsonPath.read(second, "$.readAt")).isEqualTo(JsonPath.read(first, "$.readAt"));
        call(get(NOTIFICATIONS + "/unread-count"), anna).andExpect(jsonPath("$.unread").value(0));
    }

    @Test
    void aNotificationOfSomebodyElseIsNotFoundAndStaysUntouched() throws Exception {
        Member anna = member("notifyowner");
        Member ben = member("notifystranger");
        UUID id = notice(anna, "Private", 3, false);

        call(patch(NOTIFICATIONS + "/" + id + "/read"), ben).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        call(delete(NOTIFICATIONS + "/" + id), ben).andExpect(status().isNotFound());

        assertThat(jdbc.queryForObject("SELECT read_at FROM notifications WHERE id = ?", java.sql.Timestamp.class, id)).isNull();
        assertThat(countFor(anna)).isEqualTo(1);
    }

    @Test
    void anUnknownIdIsNotFoundAndAMalformedOneIsABadRequest() throws Exception {
        Member anna = member("notifyunknown");

        call(patch(NOTIFICATIONS + "/" + UUID.randomUUID() + "/read"), anna).andExpect(status().isNotFound());
        call(patch(NOTIFICATIONS + "/not-an-id/read"), anna).andExpect(status().isBadRequest());
    }

    @Test
    void markingAllAsReadTouchesOnlyTheCallersNotices() throws Exception {
        Member anna = member("notifyall");
        Member ben = member("notifyall2");
        notice(anna, "A1", 3, false);
        notice(anna, "A2", 2, false);
        notice(ben, "B1", 1, false);

        call(post(NOTIFICATIONS + "/read-all"), anna).andExpect(status().isOk()).andExpect(jsonPath("$.unread").value(0));

        call(get(NOTIFICATIONS + "/unread-count"), anna).andExpect(jsonPath("$.unread").value(0));
        call(get(NOTIFICATIONS + "/unread-count"), ben).andExpect(jsonPath("$.unread").value(1));
    }

    // --- deleting ------------------------------------------------------------------------------------------------------

    @Test
    void aMemberCanDeleteTheirOwnAndOnlyOnce() throws Exception {
        Member anna = member("notifydelete");
        UUID id = notice(anna, "Delete me", 3, false);
        notice(anna, "Keep me", 2, false);

        call(delete(NOTIFICATIONS + "/" + id), anna).andExpect(status().isNoContent());
        call(delete(NOTIFICATIONS + "/" + id), anna).andExpect(status().isNotFound());

        call(get(NOTIFICATIONS), anna).andExpect(jsonPath("$.content[*].title", contains("Keep me")));
    }

    // --- a new message makes one notification until the conversation is opened ----------------------------------------------

    private String startConversation(Member buyer, UUID listing) throws Exception {
        String body = postJson(CONVERSATIONS, buyer, Map.of("listingId", listing.toString())).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private void send(Member who, String conversationId, String text) throws Exception {
        postJson(CONVERSATIONS + "/" + conversationId + "/messages", who, Map.of("body", text)).andExpect(status().isCreated());
    }

    @Test
    void theFirstMessageNotifiesTheOtherPersonByNameAndLaterOnesAddNothing() throws Exception {
        Member seller = member("msgseller");
        Member buyer = member("Sita");
        String conversation = startConversation(buyer, rowsFor(seller).insert(row().title("A phone")));

        send(buyer, conversation, "Is it still available?");
        send(buyer, conversation, "Can you do Rs. 80,000?");
        send(buyer, conversation, "Hello?");

        call(get(NOTIFICATIONS), seller)
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].type").value("NEW_MESSAGE"))
                .andExpect(jsonPath("$.content[0].title").value("New message from Sita"))
                .andExpect(jsonPath("$.content[0].referenceType").value("CONVERSATION"))
                .andExpect(jsonPath("$.content[0].referenceId").value(conversation))
                .andExpect(jsonPath("$.content[0].read").value(false));
        call(get(NOTIFICATIONS), buyer).andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void openingTheConversationMarksItsNoticeReadAndTheNextMessageStartsANewOne() throws Exception {
        Member seller = member("msgseller2");
        Member buyer = member("msgbuyer2");
        String conversation = startConversation(buyer, rowsFor(seller).insert(row().title("A phone")));
        send(buyer, conversation, "First");

        call(patch(CONVERSATIONS + "/" + conversation + "/read"), seller).andExpect(status().isOk());

        call(get(NOTIFICATIONS + "/unread-count"), seller).andExpect(jsonPath("$.unread").value(0));
        send(buyer, conversation, "Second");
        call(get(NOTIFICATIONS + "/unread-count"), seller).andExpect(jsonPath("$.unread").value(1));
        call(get(NOTIFICATIONS), seller).andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test
    void eachConversationHasItsOwnNotice() throws Exception {
        Member seller = member("msgseller3");
        Member first = member("msgbuyer3a");
        Member second = member("msgbuyer3b");
        UUID listing = rowsFor(seller).insert(row().title("A phone"));
        send(first, startConversation(first, listing), "Hi from the first");
        send(second, startConversation(second, listing), "Hi from the second");

        call(get(NOTIFICATIONS + "/unread-count"), seller).andExpect(jsonPath("$.unread").value(2));
    }

    @Test
    void messagesSentAtTheSameMomentMakeOneNotice() throws Exception {
        Member seller = member("msgseller4");
        Member buyer = member("msgbuyer4");
        String conversation = startConversation(buyer, rowsFor(seller).insert(row().title("A phone")));

        var pool = Executors.newFixedThreadPool(5);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                String text = "Message number " + i;
                results.add(pool.submit(() -> postJson(CONVERSATIONS + "/" + conversation + "/messages", buyer, Map.of("body", text))
                        .andReturn().getResponse().getStatus()));
            }
            for (Future<Integer> result : results) {
                assertThat(result.get()).isEqualTo(201);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM notifications WHERE user_id = ?::uuid AND type = 'NEW_MESSAGE'", Integer.class, seller.id())).isEqualTo(1);
    }

    @Test
    void aMessageThatIsRefusedLeavesNoNotice() throws Exception {
        Member seller = member("msgseller5");
        Member buyer = member("msgbuyer5");
        String conversation = startConversation(buyer, rowsFor(seller).insert(row().title("A phone")));

        postJson(CONVERSATIONS + "/" + conversation + "/messages", buyer, Map.of("body", "   ")).andExpect(status().isBadRequest());

        assertThat(countFor(seller)).isZero();
    }
}
