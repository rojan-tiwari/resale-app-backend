package com.resalemarket.admin;

import static com.resalemarket.listing.ListingRows.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/** The report queue and the decisions on it end to end against PostgreSQL. */
@IntegrationTest
class AdminReportApiIntegrationTest extends ListingIntegrationSupportAccess {

    private static final String REPORTS = "/api/v1/admin/reports";

    private String file(Member reporter, UUID listing, String reason, String description) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("listingId", listing.toString());
        body.put("reason", reason);
        body.put("description", description);
        String response = postJson("/api/v1/reports", reporter, body).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.read(response, "$.id");
    }

    private ResultActions decide(Member administrator, String reportId, String status, String note, Boolean removeListing) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("note", note);
        body.put("removeListing", removeListing);
        return call(patch(REPORTS + "/" + reportId).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)), administrator);
    }

    private void ageBy(String reportId, int minutes) {
        jdbc.update("UPDATE listing_reports SET created_at = now() - make_interval(mins => ?) WHERE id = ?::uuid", minutes, reportId);
    }

    private String reportStatus(String reportId) {
        return jdbc.queryForObject("SELECT status FROM listing_reports WHERE id = ?::uuid", String.class, reportId);
    }

    private int audited(String action, String reportId) {
        return jdbc.queryForObject("SELECT count(*) FROM admin_audit_logs WHERE action = ? AND target_id = ?", Integer.class, action, reportId);
    }

    // --- the door ------------------------------------------------------------------------------------------------------

    @Test
    void onlyAdministratorsMayUseIt() throws Exception {
        Member member = member("arnotadmin");
        String id = UUID.randomUUID().toString();

        call(get(REPORTS), null).andExpect(status().isUnauthorized());
        call(get(REPORTS), member).andExpect(status().isForbidden());
        call(get(REPORTS + "/" + id), member).andExpect(status().isForbidden());
        decide(member, id, "DISMISSED", null, null).andExpect(status().isForbidden());
        decide(null, id, "DISMISSED", null, null).andExpect(status().isUnauthorized());
    }

    // --- the queue -----------------------------------------------------------------------------------------------------

    @Test
    void theQueueNamesTheReporterTheListingAndTheSellerAndIsWorkedOldestFirst() throws Exception {
        Member administrator = adminMember("aradmin1");
        Member seller = member("arseller1");
        Member first = member("arreporter1a");
        Member second = member("arreporter1b");
        UUID listing = rowsFor(seller).insert(row().title("Dubious iPhone"));
        String older = file(first, listing, "SCAM_FRAUD", "Wants an advance payment");
        String newer = file(second, listing, "DUPLICATE", null);
        ageBy(older, 60);
        ageBy(newer, 5);

        call(get(REPORTS + "?status=OPEN&listingId=" + listing), administrator)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[*].id", contains(older, newer)))
                .andExpect(jsonPath("$.content[0].reason").value("SCAM_FRAUD"))
                .andExpect(jsonPath("$.content[0].description").value("Wants an advance payment"))
                .andExpect(jsonPath("$.content[0].status").value("OPEN"))
                .andExpect(jsonPath("$.content[0].reporter.displayName").value("arreporter1a"))
                .andExpect(jsonPath("$.content[0].reporter.email").value(first.email()))
                .andExpect(jsonPath("$.content[0].listing.listing.title").value("Dubious iPhone"))
                .andExpect(jsonPath("$.content[0].listing.listing.status").value("ACTIVE"))
                .andExpect(jsonPath("$.content[0].listing.seller.displayName").value("arseller1"))
                .andExpect(jsonPath("$.content[0].listing.unhandledReports").value(2))
                .andExpect(jsonPath("$.content[0].reviewer").doesNotExist());
    }

    @Test
    void handledReportsComeNewestFirstAndTheFiltersCombine() throws Exception {
        Member administrator = adminMember("aradmin2");
        Member seller = member("arseller2");
        Member reporter = member("arreporter2");
        UUID one = rowsFor(seller).insert(row().title("Ad one"));
        UUID two = rowsFor(seller).insert(row().title("Ad two"));
        String first = file(reporter, one, "SPAM", null);
        String second = file(reporter, two, "SCAM_FRAUD", null);
        decide(administrator, first, "DISMISSED", null, null).andExpect(status().isOk());
        decide(administrator, second, "RESOLVED", "Fixed", null).andExpect(status().isOk());
        ageBy(first, 30);
        ageBy(second, 10);

        call(get(REPORTS + "?listingId=" + one + "&status=DISMISSED"), administrator).andExpect(jsonPath("$.content", hasSize(1))).andExpect(jsonPath("$.content[0].id").value(first));
        call(get(REPORTS + "?reason=SCAM_FRAUD&listingId=" + two), administrator).andExpect(jsonPath("$.content[0].id").value(second));
        call(get(REPORTS + "?reason=SPAM&listingId=" + two), administrator).andExpect(jsonPath("$.content", hasSize(0)));
        call(get(REPORTS + "?status=BOGUS"), administrator).andExpect(status().isBadRequest());
        call(get(REPORTS + "?reason=BOGUS"), administrator).andExpect(status().isBadRequest());
    }

    @Test
    void oneReportCanBeReadAndAnUnknownOneIsNotFound() throws Exception {
        Member administrator = adminMember("aradmin3");
        Member seller = member("arseller3");
        Member reporter = member("arreporter3");
        String id = file(reporter, rowsFor(seller).insert(row().title("An ad")), "SPAM", null);

        call(get(REPORTS + "/" + id), administrator).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
        call(get(REPORTS + "/" + UUID.randomUUID()), administrator).andExpect(status().isNotFound());
        call(get(REPORTS + "/not-an-id"), administrator).andExpect(status().isBadRequest());
    }

    @Test
    void theAdministratorsListingListShowsHowManyReportsWait() throws Exception {
        Member administrator = adminMember("aradmin4");
        Member seller = member("arseller4");
        Member reporter = member("arreporter4");
        UUID reported = rowsFor(seller).insert(row().title("Reported ad"));
        rowsFor(seller).insert(row().title("Clean ad"));
        file(reporter, reported, "SPAM", null);

        call(get("/api/v1/admin/listings?sellerId=" + seller.id() + "&query=Reported"), administrator).andExpect(jsonPath("$.content[0].unhandledReports").value(1));
        call(get("/api/v1/admin/listings?sellerId=" + seller.id() + "&query=Clean"), administrator).andExpect(jsonPath("$.content[0].unhandledReports").value(0));
    }

    // --- deciding ------------------------------------------------------------------------------------------------------

    @Test
    void takingAReportUpDoesNotTellTheReporter() throws Exception {
        Member administrator = adminMember("aradmin5");
        Member seller = member("arseller5");
        Member reporter = member("arreporter5");
        String id = file(reporter, rowsFor(seller).insert(row().title("An ad")), "SPAM", null);

        decide(administrator, id, "UNDER_REVIEW", null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNDER_REVIEW"))
                .andExpect(jsonPath("$.reviewer.id").value(administrator.id()))
                .andExpect(jsonPath("$.reviewedAt").isNotEmpty());

        call(get("/api/v1/notifications"), reporter).andExpect(jsonPath("$.totalElements").value(0));
        assertThat(audited("REPORT_REVIEW_STARTED", id)).isEqualTo(1);
    }

    @Test
    void resolvingTellsTheReporterAndLeavesTheListingLive() throws Exception {
        Member administrator = adminMember("aradmin6");
        Member seller = member("arseller6");
        Member reporter = member("arreporter6");
        UUID listing = rowsFor(seller).insert(row().title("An ad"));
        String id = file(reporter, listing, "MISLEADING_DESCRIPTION", null);

        decide(administrator, id, "RESOLVED", "The seller corrected the description", false)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.resolutionNote").value("The seller corrected the description"));

        call(get("/api/v1/notifications"), reporter)
                .andExpect(jsonPath("$.content[0].type").value("REPORT_RESOLVED"))
                .andExpect(jsonPath("$.content[0].referenceType").value("REPORT"))
                .andExpect(jsonPath("$.content[0].referenceId").value(id));
        assertThat(statusInDatabase(listing.toString())).isEqualTo("ACTIVE");
        call(get("/api/v1/notifications"), seller).andExpect(jsonPath("$.totalElements").value(0));
        assertThat(audited("REPORT_RESOLVED", id)).isEqualTo(1);
    }

    @Test
    void resolvingWithATakeDownRejectsTheListingTellsTheSellerAndClosesEveryOtherReport() throws Exception {
        Member administrator = adminMember("aradmin7");
        Member seller = member("arseller7");
        Member first = member("arreporter7a");
        Member second = member("arreporter7b");
        Member third = member("arreporter7c");
        UUID listing = rowsFor(seller).insert(row().title("Fake phone"));
        UUID untouched = rowsFor(seller).insert(row().title("Honest phone"));
        String decided = file(first, listing, "SCAM_FRAUD", "Wants money first");
        String other = file(second, listing, "SCAM_FRAUD", null);
        String underReview = file(third, listing, "SPAM", null);
        String elsewhere = file(first, untouched, "SPAM", null);
        decide(administrator, underReview, "UNDER_REVIEW", null, null).andExpect(status().isOk());

        decide(administrator, decided, "RESOLVED", "Photos copied from another website", true)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.listing.listing.status").value("REJECTED"))
                .andExpect(jsonPath("$.listing.rejectionReason").value("Photos copied from another website"));

        assertThat(statusInDatabase(listing.toString())).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT rejection_reason FROM listings WHERE id = ?::uuid", String.class, listing)).isEqualTo("Photos copied from another website");
        assertThat(reportStatus(other)).isEqualTo("RESOLVED");
        assertThat(reportStatus(underReview)).isEqualTo("RESOLVED");
        assertThat(reportStatus(elsewhere)).as("a report about another listing is not touched").isEqualTo("OPEN");
        for (Member reporter : List.of(first, second, third)) {
            call(get("/api/v1/notifications?size=10"), reporter)
                    .andExpect(jsonPath("$.content[?(@.type=='REPORT_RESOLVED')].body", org.hamcrest.Matchers.hasItem("We took the ad down.")));
        }
        call(get("/api/v1/notifications"), seller)
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].type").value("LISTING_REJECTED"))
                .andExpect(jsonPath("$.content[0].body").value("\"Fake phone\": Photos copied from another website"));
        call(get("/api/v1/listings/" + listing), null).andExpect(status().isNotFound());
        assertThat(audited("REPORT_RESOLVED", decided) + audited("REPORT_RESOLVED", other) + audited("REPORT_RESOLVED", underReview)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_logs WHERE action = 'LISTING_REJECTED' AND target_id = ?", Integer.class, listing.toString())).isEqualTo(1);
    }

    @Test
    void dismissingTellsTheReporterButNotWhy() throws Exception {
        Member administrator = adminMember("aradmin8");
        Member seller = member("arseller8");
        Member reporter = member("arreporter8");
        UUID listing = rowsFor(seller).insert(row().title("A genuine ad"));
        String id = file(reporter, listing, "SCAM_FRAUD", null);

        decide(administrator, id, "DISMISSED", "Seller is a registered shop", null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISMISSED"));

        String notifications = call(get("/api/v1/notifications"), reporter).andExpect(jsonPath("$.content[0].type").value("REPORT_DISMISSED")).andReturn().getResponse().getContentAsString();
        assertThat(notifications).doesNotContain("registered shop");
        assertThat(statusInDatabase(listing.toString())).isEqualTo("ACTIVE");
        assertThat(audited("REPORT_DISMISSED", id)).isEqualTo(1);
    }

    @Test
    void aHandledReportIsFinalAndNothingNewIsRecordedWhenItIsDecidedAgain() throws Exception {
        Member administrator = adminMember("aradmin9");
        Member seller = member("arseller9");
        Member reporter = member("arreporter9");
        String id = file(reporter, rowsFor(seller).insert(row().title("An ad")), "SPAM", null);
        decide(administrator, id, "DISMISSED", null, null).andExpect(status().isOk());

        decide(administrator, id, "RESOLVED", null, null).andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("BUSINESS_RULE_VIOLATION"));
        decide(administrator, id, "DISMISSED", null, null).andExpect(status().isUnprocessableContent());

        assertThat(reportStatus(id)).isEqualTo("DISMISSED");
        assertThat(audited("REPORT_DISMISSED", id)).isEqualTo(1);
        call(get("/api/v1/notifications"), reporter).andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void badDecisionsAreRefusedBeforeAnythingChanges() throws Exception {
        Member administrator = adminMember("aradmin10");
        Member seller = member("arseller10");
        Member reporter = member("arreporter10");
        UUID listing = rowsFor(seller).insert(row().title("An ad"));
        String id = file(reporter, listing, "SPAM", null);

        decide(administrator, id, "OPEN", null, null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("status"));
        decide(administrator, id, "WHATEVER", null, null).andExpect(status().isBadRequest());
        decide(administrator, id, null, null, null).andExpect(status().isBadRequest());
        decide(administrator, id, "DISMISSED", "No", true).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("removeListing"));
        decide(administrator, id, "RESOLVED", null, true).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("note"));
        decide(administrator, id, "RESOLVED", "n".repeat(501), true).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("note"));
        decide(administrator, id, "RESOLVED", "n".repeat(1001), null).andExpect(status().isBadRequest());
        decide(administrator, UUID.randomUUID().toString(), "DISMISSED", null, null).andExpect(status().isNotFound());

        assertThat(reportStatus(id)).isEqualTo("OPEN");
        assertThat(statusInDatabase(listing.toString())).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_logs WHERE target_id = ?", Integer.class, id)).isZero();
    }

    @Test
    void aTakeDownOfAListingThatIsAlreadyGoneStillResolvesTheReport() throws Exception {
        Member administrator = adminMember("aradmin11");
        Member seller = member("arseller11");
        Member reporter = member("arreporter11");
        UUID listing = rowsFor(seller).insert(row().title("An ad"));
        String id = file(reporter, listing, "SPAM", null);
        jdbc.update("UPDATE listings SET status = 'ARCHIVED' WHERE id = ?", listing);

        decide(administrator, id, "RESOLVED", "The seller already withdrew it", true).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RESOLVED"));

        assertThat(statusInDatabase(listing.toString())).isEqualTo("ARCHIVED");
        call(get("/api/v1/notifications"), seller).andExpect(jsonPath("$.totalElements").value(0));
        call(get("/api/v1/notifications"), reporter).andExpect(jsonPath("$.content[0].body").value("We reviewed your report and it is resolved."));
    }

    @Test
    void anAdministratorCannotTakeDownTheirOwnListingThroughAReportAndNothingIsChanged() throws Exception {
        Member administrator = adminMember("aradmin12");
        Member reporter = member("arreporter12");
        UUID listing = rowsFor(administrator).insert(row().title("The administrator's own ad"));
        String id = file(reporter, listing, "SPAM", null);

        decide(administrator, id, "RESOLVED", "Removing", true).andExpect(status().isUnprocessableContent());

        assertThat(reportStatus(id)).as("the whole decision is rolled back").isEqualTo("OPEN");
        assertThat(statusInDatabase(listing.toString())).isEqualTo("ACTIVE");
        assertThat(audited("REPORT_RESOLVED", id)).isZero();
        call(get("/api/v1/notifications"), reporter).andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void twoAdministratorsDecidingOnOneReportAtTheSameMomentMakeOneDecision() throws Exception {
        Member first = adminMember("aradmin13");
        Member second = adminMember("aradmin14");
        Member seller = member("arseller13");
        Member reporter = member("arreporter13");
        String id = file(reporter, rowsFor(seller).insert(row().title("An ad")), "SPAM", null);

        var pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (Member by : List.of(first, second)) {
                results.add(pool.submit(() -> decide(by, id, "DISMISSED", "At the same moment", null).andReturn().getResponse().getStatus()));
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get());
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 422);
        } finally {
            pool.shutdownNow();
        }
        assertThat(audited("REPORT_DISMISSED", id)).isEqualTo(1);
        call(get("/api/v1/notifications"), reporter).andExpect(jsonPath("$.totalElements").value(1));
    }
}
