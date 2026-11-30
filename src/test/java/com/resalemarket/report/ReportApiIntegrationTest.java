package com.resalemarket.report;

import static com.resalemarket.listing.ListingRows.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.resalemarket.listing.ListingIntegrationSupportAccess;
import com.resalemarket.support.IntegrationTest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** Reporting a listing end to end against PostgreSQL: who may, what is refused, and the one-open-report rule. */
@IntegrationTest
class ReportApiIntegrationTest extends ListingIntegrationSupportAccess {

    private static final String REPORTS = "/api/v1/reports";

    private ResultActions report(Member who, UUID listing, String reason, String description) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("listingId", listing.toString());
        body.put("reason", reason);
        body.put("description", description);
        return postJson(REPORTS, who, body);
    }

    private int reportsBy(Member who) {
        return jdbc.queryForObject("SELECT count(*) FROM listing_reports WHERE reporter_id = ?::uuid", Integer.class, who.id());
    }

    @Test
    void aReportNeedsASignIn() throws Exception {
        report(null, UUID.randomUUID(), "SPAM", null).andExpect(status().isUnauthorized());
    }

    @Test
    void aMemberReportsALiveListingAndItWaitsForAnAdministrator() throws Exception {
        Member seller = member("rpseller1");
        Member reporter = member("rpreporter1");
        UUID listing = rowsFor(seller).insert(row().title("Too good to be true"));

        report(reporter, listing, "SCAM_FRAUD", "  Asks for money before showing the phone  ")
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.listingId").value(listing.toString()))
                .andExpect(jsonPath("$.reason").value("SCAM_FRAUD"))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty());

        Map<String, Object> stored = jdbc.queryForMap("SELECT reason, description, status, reviewed_by FROM listing_reports WHERE reporter_id = ?::uuid", reporter.id());
        assertThat(stored.get("description")).isEqualTo("Asks for money before showing the phone");
        assertThat(stored.get("status")).isEqualTo("OPEN");
        assertThat(stored.get("reviewed_by")).isNull();
    }

    @Test
    void everyReasonOfTheSpecificationIsAccepted() throws Exception {
        Member seller = member("rpseller2");
        Member reporter = member("rpreporter2");
        for (String reason : List.of("SCAM_FRAUD", "MISLEADING_DESCRIPTION", "PROHIBITED_ITEM", "DUPLICATE", "SPAM")) {
            UUID listing = rowsFor(seller).insert(row().title("Ad for " + reason));
            report(reporter, listing, reason, null).andExpect(status().isCreated());
        }
        UUID other = rowsFor(seller).insert(row().title("Ad for other"));
        report(reporter, other, "OTHER", "Not what the photos show").andExpect(status().isCreated());

        assertThat(reportsBy(reporter)).isEqualTo(6);
    }

    @Test
    void otherNeedsAnExplanationAndAnUnknownReasonIsABadRequest() throws Exception {
        Member seller = member("rpseller3");
        Member reporter = member("rpreporter3");
        UUID listing = rowsFor(seller).insert(row().title("An ad"));

        report(reporter, listing, "OTHER", null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("description"));
        report(reporter, listing, "OTHER", "    ").andExpect(status().isBadRequest());
        report(reporter, listing, "BORING", null).andExpect(status().isBadRequest());
        report(reporter, listing, "SPAM", "x".repeat(1001)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("description"));
        postJson(REPORTS, reporter, Map.of("reason", "SPAM")).andExpect(status().isBadRequest());
        postJson(REPORTS, reporter, Map.of("listingId", "not-an-id", "reason", "SPAM")).andExpect(status().isBadRequest());

        assertThat(reportsBy(reporter)).isZero();
    }

    @Test
    void aMemberCannotReportTheirOwnListing() throws Exception {
        Member seller = member("rpseller4");
        UUID listing = rowsFor(seller).insert(row().title("My own ad"));

        report(seller, listing, "SPAM", null).andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("BUSINESS_RULE_VIOLATION"));

        assertThat(reportsBy(seller)).isZero();
    }

    @Test
    void onlyALiveListingCanBeReportedAndEverythingElseLooksNonExistent() throws Exception {
        Member seller = member("rpseller5");
        Member reporter = member("rpreporter5");

        for (String notLive : List.of("DRAFT", "PENDING_REVIEW", "SOLD", "REJECTED", "ARCHIVED")) {
            report(reporter, rowsFor(seller).insert(row().status(notLive)), "SPAM", null).andExpect(status().isNotFound());
        }
        report(reporter, UUID.randomUUID(), "SPAM", null).andExpect(status().isNotFound());
        UUID reserved = rowsFor(seller).insert(row().status("RESERVED"));
        report(reporter, reserved, "SPAM", null).andExpect(status().isCreated());

        assertThat(reportsBy(reporter)).isEqualTo(1);
    }

    @Test
    void aListingOfASuspendedSellerCannotBeReported() throws Exception {
        Member seller = member("rpseller6");
        Member reporter = member("rpreporter6");
        UUID listing = rowsFor(seller).insert(row().title("Ad of a suspended member"));
        jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?::uuid", seller.id());

        report(reporter, listing, "SPAM", null).andExpect(status().isNotFound());
    }

    @Test
    void aSuspendedMemberWithAStillValidTokenCannotReport() throws Exception {
        Member seller = member("rpseller7");
        Member reporter = member("rpreporter7");
        UUID listing = rowsFor(seller).insert(row().title("An ad"));
        jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?::uuid", reporter.id());

        report(reporter, listing, "SPAM", null).andExpect(status().isUnauthorized());
    }

    @Test
    void reportingTheSameListingTwiceIsAConflictUntilTheFirstReportIsHandled() throws Exception {
        Member seller = member("rpseller8");
        Member reporter = member("rpreporter8");
        Member other = member("rpreporter8b");
        UUID listing = rowsFor(seller).insert(row().title("A suspicious ad"));

        report(reporter, listing, "SPAM", null).andExpect(status().isCreated());
        report(reporter, listing, "SCAM_FRAUD", "Different reason, same ad").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONFLICT"));
        report(other, listing, "SPAM", null).andExpect(status().isCreated());   // another member may report the same ad
        jdbc.update("UPDATE listing_reports SET status = 'DISMISSED', reviewed_at = now() WHERE reporter_id = ?::uuid", reporter.id());
        report(reporter, listing, "SPAM", null).andExpect(status().isCreated());   // after the decision a new report is allowed

        assertThat(reportsBy(reporter)).isEqualTo(2);
    }

    @Test
    void simultaneousReportsOfTheSameListingMakeOneReport() throws Exception {
        Member seller = member("rpseller9");
        Member reporter = member("rpreporter9");
        UUID listing = rowsFor(seller).insert(row().title("A suspicious ad"));

        var pool = Executors.newFixedThreadPool(5);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                results.add(pool.submit(() -> report(reporter, listing, "SPAM", null).andReturn().getResponse().getStatus()));
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get());
            }
            assertThat(statuses).containsOnly(201, 409);
            assertThat(statuses.stream().filter(s -> s == 201).count()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(reportsBy(reporter)).isEqualTo(1);
    }
}
