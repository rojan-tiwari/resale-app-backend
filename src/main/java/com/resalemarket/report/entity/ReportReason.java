package com.resalemarket.report.entity;

/** Why a listing was reported; mirrors {@code chk_listing_reports_reason}. */
public enum ReportReason {
    SCAM_FRAUD,
    MISLEADING_DESCRIPTION,
    PROHIBITED_ITEM,
    DUPLICATE,
    SPAM,
    /** Needs an explanation ({@code chk_listing_reports_other_needs_description}). */
    OTHER
}
