package com.resalemarket.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.resalemarket.report.entity.ReportStatus;
import java.util.EnumSet;
import org.junit.jupiter.api.Test;

class ReportStatusTest {

    @Test
    void aReportMovesForwardOnly() {
        assertThat(ReportStatus.OPEN.next()).containsExactlyInAnyOrder(ReportStatus.UNDER_REVIEW, ReportStatus.RESOLVED, ReportStatus.DISMISSED);
        assertThat(ReportStatus.UNDER_REVIEW.next()).containsExactlyInAnyOrder(ReportStatus.RESOLVED, ReportStatus.DISMISSED);
        assertThat(ReportStatus.RESOLVED.next()).isEmpty();
        assertThat(ReportStatus.DISMISSED.next()).isEmpty();
    }

    @Test
    void theUnhandledStatusesAreExactlyThoseTheDatabaseLimitsOneReportPerMemberTo() {
        // ux_listing_reports_open_per_reporter is `WHERE status IN ('OPEN', 'UNDER_REVIEW')`
        assertThat(ReportStatus.UNHANDLED).isEqualTo(EnumSet.of(ReportStatus.OPEN, ReportStatus.UNDER_REVIEW));
        assertThat(ReportStatus.OPEN.isFinal()).isFalse();
        assertThat(ReportStatus.UNDER_REVIEW.isFinal()).isFalse();
        assertThat(ReportStatus.RESOLVED.isFinal()).isTrue();
        assertThat(ReportStatus.DISMISSED.isFinal()).isTrue();
    }
}
