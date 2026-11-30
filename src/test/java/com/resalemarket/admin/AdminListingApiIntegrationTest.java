package com.resalemarket.admin;

import static com.resalemarket.listing.ListingRows.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.resalemarket.listing.ListingIntegrationSupportAccess;
import com.resalemarket.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The administrator's view of listings and what moderating one does, against PostgreSQL. */
@IntegrationTest
class AdminListingApiIntegrationTest extends ListingIntegrationSupportAccess {

    private static final String ADMIN_LISTINGS = "/api/v1/admin/listings";

    private void ageBy(UUID listing, int minutes) {
        jdbc.update("UPDATE listings SET created_at = now() - make_interval(mins => ?) WHERE id = ?", minutes, listing);
    }

    private List<Map<String, Object>> trail(String action, UUID listing) {
        return jdbc.queryForList(
                "SELECT actor_id::text AS actor, details::text AS details FROM admin_audit_logs WHERE action = ? AND target_id = ?", action, listing.toString());
    }

    // --- the door ------------------------------------------------------------------------------------------------------

    @Test
    void onlyAdministratorsMayUseIt() throws Exception {
        call(get(ADMIN_LISTINGS), null).andExpect(status().isUnauthorized());
        call(get(ADMIN_LISTINGS), member("alsmember")).andExpect(status().isForbidden());
    }

    // --- the list ------------------------------------------------------------------------------------------------------

    @Test
    void theListShowsEveryStatusWithWhoSellsIt() throws Exception {
        Member administrator = adminMember("aladmin1");
        Member seller = member("alseller1");
        rowsFor(seller).insert(row().title("Live phone"));
        rowsFor(seller).insert(row().title("Waiting phone").status("PENDING_REVIEW"));
        rowsFor(seller).insert(row().title("Draft phone").status("DRAFT"));
        rowsFor(seller).insert(row().title("Archived phone").status("ARCHIVED"));

        call(get(ADMIN_LISTINGS + "?sellerId=" + seller.id()), administrator)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.content[0].seller.id").value(seller.id()))
                .andExpect(jsonPath("$.content[0].seller.displayName").value("alseller1"))
                .andExpect(jsonPath("$.content[0].seller.email").value(seller.email()))
                .andExpect(jsonPath("$.content[0].seller.status").value("ACTIVE"))
                .andExpect(jsonPath("$.content[0].listing.category.name").value("Mobiles & Tablets"))
                .andExpect(jsonPath("$.content[*].listing.status").value(org.hamcrest.Matchers.containsInAnyOrder("ACTIVE", "PENDING_REVIEW", "DRAFT", "ARCHIVED")));
        call(get(ADMIN_LISTINGS + "?sellerId=" + seller.id() + "&status=DRAFT"), administrator)
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].listing.title").value("Draft phone"));
    }

    @Test
    void aSuspendedSellerIsStillNamedForTheAdministrator() throws Exception {
        Member administrator = adminMember("aladmin2");
        Member seller = member("alsuspended");
        rowsFor(seller).insert(row().title("Ad of a suspended member"));
        jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?::uuid", seller.id());

        call(get(ADMIN_LISTINGS + "?sellerId=" + seller.id()), administrator)
                .andExpect(jsonPath("$.content[0].seller.displayName").value("alsuspended"))
                .andExpect(jsonPath("$.content[0].seller.status").value("SUSPENDED"));
    }

    @Test
    void theTitleOrTheIdFindsAListing() throws Exception {
        Member administrator = adminMember("aladmin3");
        Member seller = member("alseller3");
        UUID wanted = rowsFor(seller).insert(row().title("Rare Vintage Camera"));
        rowsFor(seller).insert(row().title("Common phone"));

        call(get(ADMIN_LISTINGS + "?query=vintage"), administrator).andExpect(jsonPath("$.content", hasSize(1))).andExpect(jsonPath("$.content[0].listing.id").value(wanted.toString()));
        call(get(ADMIN_LISTINGS + "?query=" + wanted), administrator).andExpect(jsonPath("$.content", hasSize(1)));
        call(get(ADMIN_LISTINGS + "?query=%25"), administrator).andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void theReviewQueueIsWorkedOldestFirstAndEverythingElseNewestFirst() throws Exception {
        Member administrator = adminMember("aladmin4");
        Member seller = member("alseller4");
        UUID older = rowsFor(seller).insert(row().title("Submitted first").status("PENDING_REVIEW"));
        UUID newer = rowsFor(seller).insert(row().title("Submitted second").status("PENDING_REVIEW"));
        ageBy(older, 30);
        ageBy(newer, 5);

        call(get(ADMIN_LISTINGS + "?sellerId=" + seller.id() + "&status=PENDING_REVIEW"), administrator)
                .andExpect(jsonPath("$.content[*].listing.title", contains("Submitted first", "Submitted second")));
        call(get(ADMIN_LISTINGS + "?sellerId=" + seller.id()), administrator)
                .andExpect(jsonPath("$.content[*].listing.title", contains("Submitted second", "Submitted first")));
    }

    @Test
    void pagingWorksAndASortFromTheCallerIsIgnored() throws Exception {
        Member administrator = adminMember("aladmin5");
        Member seller = member("alseller5");
        for (int i = 0; i < 5; i++) {
            ageBy(rowsFor(seller).insert(row().title("Paged " + i)), (5 - i) * 10);
        }

        call(get(ADMIN_LISTINGS + "?sellerId=" + seller.id() + "&size=2&page=1&sort=title,asc"), administrator)
                .andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.content[*].listing.title", contains("Paged 2", "Paged 1")));
    }

    @Test
    void aFilterValueThatIsNotKnownIsABadRequest() throws Exception {
        Member administrator = adminMember("aladmin6");

        call(get(ADMIN_LISTINGS + "?status=ALMOST"), administrator).andExpect(status().isBadRequest());
        call(get(ADMIN_LISTINGS + "?sellerId=nobody"), administrator).andExpect(status().isBadRequest());
    }

    // --- moderating ----------------------------------------------------------------------------------------------------

    @Test
    void approvingTellsTheSellerAndIsOnTheTrail() throws Exception {
        Member administrator = adminMember("aladmin7");
        Member seller = member("alseller7");
        UUID listing = rowsFor(seller).insert(row().title("Waiting for approval").status("PENDING_REVIEW"));

        setStatus(administrator, listing.toString(), "ACTIVE").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));

        call(get("/api/v1/notifications"), seller)
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].type").value("LISTING_APPROVED"))
                .andExpect(jsonPath("$.content[0].title").value("Your ad was approved"))
                .andExpect(jsonPath("$.content[0].body").value("\"Waiting for approval\" is now live."))
                .andExpect(jsonPath("$.content[0].referenceType").value("LISTING"))
                .andExpect(jsonPath("$.content[0].referenceId").value(listing.toString()));
        List<Map<String, Object>> entries = trail("LISTING_APPROVED", listing);
        assertThat(entries).hasSize(1);
        assertThat(entries.getFirst().get("actor")).isEqualTo(administrator.id());
        assertThat((String) entries.getFirst().get("details")).contains("PENDING_REVIEW").contains("ACTIVE").contains("Waiting for approval");
    }

    @Test
    void rejectingGivesTheSellerTheReasonAndKeepsItOnTheTrail() throws Exception {
        Member administrator = adminMember("aladmin8");
        Member seller = member("alseller8");
        UUID listing = rowsFor(seller).insert(row().title("Suspicious deal"));

        setStatus(administrator, listing.toString(), "REJECTED", "The photos are copied from another website").andExpect(status().isOk());

        call(get("/api/v1/notifications"), seller)
                .andExpect(jsonPath("$.content[0].type").value("LISTING_REJECTED"))
                .andExpect(jsonPath("$.content[0].body").value("\"Suspicious deal\": The photos are copied from another website"));
        assertThat((String) trail("LISTING_REJECTED", listing).getFirst().get("details")).contains("The photos are copied from another website");
        call(get(ADMIN_LISTINGS + "?sellerId=" + seller.id()), administrator).andExpect(jsonPath("$.content[0].rejectionReason").value("The photos are copied from another website"));
        call(get("/api/v1/listings/" + listing), null).andExpect(status().isNotFound());
    }

    @Test
    void takingAListingDownTellsTheSeller() throws Exception {
        Member administrator = adminMember("aladmin9");
        Member seller = member("alseller9");
        UUID listing = rowsFor(seller).insert(row().title("Unwanted ad"));

        call(delete("/api/v1/listings/" + listing), administrator).andExpect(status().isNoContent());

        call(get("/api/v1/notifications"), seller)
                .andExpect(jsonPath("$.content[0].type").value("LISTING_TAKEN_DOWN"))
                .andExpect(jsonPath("$.content[0].title").value("Your ad was taken down"));
        assertThat(trail("LISTING_TAKEN_DOWN", listing)).hasSize(1);
    }

    @Test
    void aRefusedModerationLeavesNoTraceAndTellsNobody() throws Exception {
        Member administrator = adminMember("aladmin10");
        Member seller = member("alseller10");
        UUID listing = rowsFor(seller).insert(row().title("Fine ad"));

        setStatus(administrator, listing.toString(), "REJECTED", null).andExpect(status().isBadRequest());
        setStatus(administrator, listing.toString(), "SOLD").andExpect(status().isUnprocessableContent());

        assertThat(trail("LISTING_REJECTED", listing)).isEmpty();
        call(get("/api/v1/notifications"), seller).andExpect(jsonPath("$.totalElements").value(0));
        assertThat(statusInDatabase(listing.toString())).isEqualTo("ACTIVE");
    }

    @Test
    void anAdministratorsOwnListingIsTheirOwnBusiness() throws Exception {
        Member administrator = adminMember("aladmin11");
        UUID listing = rowsFor(administrator).insert(row().title("My own bike"));

        setStatus(administrator, listing.toString(), "SOLD").andExpect(status().isOk());

        assertThat(trail("LISTING_TAKEN_DOWN", listing)).isEmpty();
        call(get("/api/v1/notifications"), administrator).andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void aSellerMovingTheirOwnListingIsNeverOnTheTrail() throws Exception {
        Member seller = member("alseller12");
        UUID listing = rowsFor(seller).insert(row().title("Mine"));

        setStatus(seller, listing.toString(), "RESERVED").andExpect(status().isOk());
        call(delete("/api/v1/listings/" + listing), seller).andExpect(status().isNoContent());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_logs WHERE target_id = ?", Integer.class, listing.toString())).isZero();
        call(get("/api/v1/notifications"), seller).andExpect(jsonPath("$.totalElements").value(0));
    }
}
