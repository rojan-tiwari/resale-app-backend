package com.resalemarket.report.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

/**
 * A member's report of a listing. The listing and the people are plain ids of other modules. A member may have only one unhandled
 * report per listing ({@code ux_listing_reports_open_per_reporter}); the state changes go through the methods below, and the
 * database keeps a handled report's {@code reviewed_at} filled ({@code chk_listing_reports_reviewed}).
 */
@Entity
@Table(name = "listing_reports")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ListingReport {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "listing_id", nullable = false, updatable = false)
    private UUID listingId;

    @Column(name = "reporter_id", nullable = false, updatable = false)
    private UUID reporterId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 30)
    private ReportReason reason;

    @Column(updatable = false, length = 1000)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReportStatus status = ReportStatus.OPEN;

    /** The administrator who last acted on it. */
    @Column(name = "reviewed_by")
    private UUID reviewedBy;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "resolution_note", length = 1000)
    private String resolutionNote;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    public static ListingReport file(UUID listingId, UUID reporterId, ReportReason reason, String description) {
        ListingReport report = new ListingReport();
        report.listingId = listingId;
        report.reporterId = reporterId;
        report.reason = reason;
        report.description = description;
        return report;
    }

    /** An administrator took it up. */
    public void startReview(UUID administratorId, Instant now) {
        status = ReportStatus.UNDER_REVIEW;
        reviewedBy = administratorId;
        reviewedAt = now;
    }

    /** Action was taken (or the problem was real and is fixed). Final. */
    public void resolve(UUID administratorId, Instant now, String note) {
        finish(ReportStatus.RESOLVED, administratorId, now, note);
    }

    /** No violation was found. Final. */
    public void dismiss(UUID administratorId, Instant now, String note) {
        finish(ReportStatus.DISMISSED, administratorId, now, note);
    }

    private void finish(ReportStatus outcome, UUID administratorId, Instant now, String note) {
        status = outcome;
        reviewedBy = administratorId;
        reviewedAt = now;
        resolutionNote = note;
    }
}
