package com.resalemarket.report.entity;

import java.util.EnumSet;
import java.util.Set;

/**
 * Where a report is in its life; mirrors {@code chk_listing_reports_status}.
 * <pre>  OPEN -> UNDER_REVIEW -> RESOLVED | DISMISSED        OPEN -> RESOLVED | DISMISSED</pre>
 * A report that is resolved or dismissed is final.
 */
public enum ReportStatus {
    OPEN,
    UNDER_REVIEW,
    RESOLVED,
    DISMISSED;

    /** Reports that still wait for a decision: the partial unique index and the "open reports" counts use exactly these. */
    public static final Set<ReportStatus> UNHANDLED = EnumSet.of(OPEN, UNDER_REVIEW);

    public boolean isFinal() {
        return !UNHANDLED.contains(this);
    }

    /** The statuses an administrator may move a report in this status to. */
    public Set<ReportStatus> next() {
        return switch (this) {
            case OPEN -> EnumSet.of(UNDER_REVIEW, RESOLVED, DISMISSED);
            case UNDER_REVIEW -> EnumSet.of(RESOLVED, DISMISSED);
            case RESOLVED, DISMISSED -> EnumSet.noneOf(ReportStatus.class);
        };
    }
}
