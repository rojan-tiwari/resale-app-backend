package com.resalemarket.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.resalemarket.audit.dto.AuditLogResponse;
import com.resalemarket.listing.ListingIntegrationSupportAccess;
import com.resalemarket.support.IntegrationTest;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** The administration area's door and the audit trail, against PostgreSQL. */
@IntegrationTest
class AuditLogApiIntegrationTest extends ListingIntegrationSupportAccess {

    private static final String AUDIT = "/api/v1/admin/audit-logs";

    @Autowired
    private AuditLogService auditLog;

    @AfterEach
    void forgetTheRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    // --- the door ------------------------------------------------------------------------------------------------------

    @Test
    void anonymousCallersAreAskedToSignInAndMembersAreRefused() throws Exception {
        call(get(AUDIT), null).andExpect(status().isUnauthorized());
        call(get(AUDIT), member("auditmember")).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void everythingUnderAdminIsClosedToMembersEvenWhereNothingExistsYet() throws Exception {
        Member member = member("auditmember2");
        Member administrator = adminMember("auditadmin0");

        call(get("/api/v1/admin/does-not-exist"), null).andExpect(status().isUnauthorized());
        call(get("/api/v1/admin/does-not-exist"), member).andExpect(status().isForbidden());
        call(get("/api/v1/admin/does-not-exist"), administrator).andExpect(status().isNotFound());
    }

    // --- reading the trail ---------------------------------------------------------------------------------------------

    @Test
    void anAdministratorReadsTheTrailNewestFirstWithTheFactsOfEachAction() throws Exception {
        Member administrator = adminMember("auditadmin1");
        UUID user = UUID.randomUUID();
        UUID listing = UUID.randomUUID();
        auditLog.record(UUID.fromString(administrator.id()), AuditAction.USER_SUSPENDED, AuditTarget.USER, user, Map.of("reason", "Spam"));
        auditLog.record(UUID.fromString(administrator.id()), AuditAction.LISTING_REJECTED, AuditTarget.LISTING, listing, Map.of("from", "PENDING_REVIEW", "to", "REJECTED"));

        call(get(AUDIT + "?actorId=" + administrator.id()), administrator)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[*].action", contains("LISTING_REJECTED", "USER_SUSPENDED")))
                .andExpect(jsonPath("$.content[0].targetType").value("LISTING"))
                .andExpect(jsonPath("$.content[0].targetId").value(listing.toString()))
                .andExpect(jsonPath("$.content[0].details.from").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.content[0].details.to").value("REJECTED"))
                .andExpect(jsonPath("$.content[1].details.reason").value("Spam"))
                .andExpect(jsonPath("$.content[0].actorEmail").value(administrator.email()))
                .andExpect(jsonPath("$.content[0].actorId").value(administrator.id()))
                .andExpect(jsonPath("$.content[0].createdAt").isNotEmpty());
    }

    @Test
    void theFiltersNarrowTheTrailAndCombine() throws Exception {
        Member first = adminMember("auditadmin2");
        Member second = adminMember("auditadmin3");
        UUID target = UUID.randomUUID();
        auditLog.record(UUID.fromString(first.id()), AuditAction.USER_SUSPENDED, AuditTarget.USER, target, Map.of());
        auditLog.record(UUID.fromString(first.id()), AuditAction.USER_REACTIVATED, AuditTarget.USER, target, Map.of());
        auditLog.record(UUID.fromString(second.id()), AuditAction.CATEGORY_CREATED, AuditTarget.CATEGORY, 7, Map.of("name", "Toys"));

        call(get(AUDIT + "?targetId=" + target), first).andExpect(jsonPath("$.content", hasSize(2)));
        call(get(AUDIT + "?actorId=" + first.id() + "&action=USER_SUSPENDED"), first)
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].action").value("USER_SUSPENDED"));
        call(get(AUDIT + "?actorId=" + second.id() + "&targetType=CATEGORY"), first)
                .andExpect(jsonPath("$.content[0].targetId").value("7"))
                .andExpect(jsonPath("$.content[0].details.name").value("Toys"));
        call(get(AUDIT + "?actorId=" + second.id() + "&targetType=USER"), first).andExpect(jsonPath("$.content", hasSize(0)));
    }

    @Test
    void pagingWorksAndASortFromTheCallerIsIgnored() throws Exception {
        Member administrator = adminMember("auditadmin4");
        for (int i = 0; i < 5; i++) {
            auditLog.record(UUID.fromString(administrator.id()), AuditAction.CATEGORY_UPDATED, AuditTarget.CATEGORY, i, Map.of("n", i));
        }

        call(get(AUDIT + "?actorId=" + administrator.id() + "&size=2&page=1&sort=action,asc"), administrator)
                .andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.content[*].targetId", contains("2", "1")));
    }

    @Test
    void aFilterValueThatIsNotKnownIsABadRequest() throws Exception {
        Member administrator = adminMember("auditadmin5");

        call(get(AUDIT + "?action=MADE_UP"), administrator).andExpect(status().isBadRequest());
        call(get(AUDIT + "?actorId=not-an-id"), administrator).andExpect(status().isBadRequest());
    }

    // --- what is recorded ----------------------------------------------------------------------------------------------

    @Test
    void theAddressIsRecordedWhenThereIsARequestAndLeftOutWhenThereIsNot() {
        UUID noRequest = UUID.randomUUID();
        UUID withRequest = UUID.randomUUID();
        RequestContextHolder.resetRequestAttributes();   // the test framework installs a mock request; start-up and jobs have none
        auditLog.record(null, AuditAction.ADMIN_BOOTSTRAPPED, AuditTarget.USER, noRequest, null);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("203.0.113.9");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        auditLog.record(null, AuditAction.ADMIN_BOOTSTRAPPED, AuditTarget.USER, withRequest, Map.of());

        assertThat(address(noRequest)).isNull();
        assertThat(address(withRequest)).isEqualTo("203.0.113.9");
        jdbc.update("DELETE FROM admin_audit_logs WHERE target_id IN (?, ?)", noRequest.toString(), withRequest.toString());
    }

    private String address(UUID target) {
        AuditLogResponse found = auditLog.search(new AuditLogFilter(null, null, target.toString(), null), PageRequest.of(0, 5)).content().getFirst();
        return found.ipAddress();
    }

    @Test
    void theAdministratorsAddressStaysReadableAfterTheirAccountIsGone() throws Exception {
        Member administrator = adminMember("auditgone");
        Member reader = adminMember("auditreader");
        UUID target = UUID.randomUUID();
        auditLog.record(UUID.fromString(administrator.id()), AuditAction.USER_SUSPENDED, AuditTarget.USER, target, Map.of());

        jdbc.update("DELETE FROM users WHERE id = ?::uuid", administrator.id());

        call(get(AUDIT + "?targetId=" + target), reader)
                .andExpect(jsonPath("$.content[0].actorId").doesNotExist())
                .andExpect(jsonPath("$.content[0].actorEmail").value(administrator.email()));
        jdbc.update("DELETE FROM admin_audit_logs WHERE target_id = ?", target.toString());
    }
}
