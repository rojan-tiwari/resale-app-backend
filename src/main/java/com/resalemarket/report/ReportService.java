package com.resalemarket.report;

import com.resalemarket.audit.AuditAction;
import com.resalemarket.audit.AuditLogService;
import com.resalemarket.audit.AuditTarget;
import com.resalemarket.common.exception.BusinessRuleException;
import com.resalemarket.common.exception.ConflictException;
import com.resalemarket.common.exception.FieldValidationException;
import com.resalemarket.common.exception.ResourceNotFoundException;
import com.resalemarket.common.response.PageResponse;
import com.resalemarket.listing.ListingService;
import com.resalemarket.notification.NotificationService;
import com.resalemarket.notification.entity.NotificationReference;
import com.resalemarket.notification.entity.NotificationType;
import com.resalemarket.report.dto.AdminReportView;
import com.resalemarket.report.dto.ReportRequest;
import com.resalemarket.report.dto.ReportResponse;
import com.resalemarket.report.dto.ReportReviewRequest;
import com.resalemarket.report.entity.ListingReport;
import com.resalemarket.report.entity.ReportReason;
import com.resalemarket.report.entity.ReportStatus;
import com.resalemarket.user.UserService;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reports of listings, from both sides: a member files one, an administrator works the queue.
 *
 * <p>An administrator's decision is one transaction: the report, the listing (when it is taken down, which tells the seller and is
 * audited by the {@code listing} module), the reporters' notifications and the audit records all happen or none does. Two
 * administrators deciding on one report are handled one after the other (the report row is locked), so the second finds it handled.
 */
@Service
@Transactional(readOnly = true)
public class ReportService {

    /** The longest note that fits the listing's rejection reason (500), which is what the seller reads when the listing is taken down. */
    static final int TAKE_DOWN_NOTE_MAX = 500;

    private final ReportRepository repository;
    private final ReportAdminRepository adminRepository;
    private final ListingService listingService;
    private final UserService userService;
    private final NotificationService notifications;
    private final AuditLogService auditLog;
    private final Clock clock;

    public ReportService(
            ReportRepository repository,
            ReportAdminRepository adminRepository,
            ListingService listingService,
            UserService userService,
            NotificationService notifications,
            AuditLogService auditLog,
            Clock clock) {
        this.repository = repository;
        this.adminRepository = adminRepository;
        this.listingService = listingService;
        this.userService = userService;
        this.notifications = notifications;
        this.auditLog = auditLog;
        this.clock = clock;
    }

    // --------------------------------------------------------------------------------------------------- the member

    /**
     * Reports a listing that is live.
     *
     * @throws ResourceNotFoundException if the listing does not exist or is not live (the same answer for both)
     * @throws BusinessRuleException     if it is the member's own listing
     * @throws FieldValidationException  if the reason is {@code OTHER} and nothing is said about what is wrong
     * @throws ConflictException         if the member already has an unhandled report about it (also when two requests race: the database decides)
     */
    @Transactional
    public ReportResponse file(UUID reporterId, ReportRequest request) {
        userService.requireActive(reporterId);
        UUID sellerId = listingService.requireLiveSeller(request.listingId());
        if (sellerId.equals(reporterId)) {
            throw new BusinessRuleException("You cannot report your own ad.");
        }
        if (request.reason() == ReportReason.OTHER && request.description() == null) {
            throw new FieldValidationException("description", "Tell us what is wrong with this ad.");
        }
        if (repository.existsByListingIdAndReporterIdAndStatusIn(request.listingId(), reporterId, ReportStatus.UNHANDLED)) {
            throw new ConflictException("You already reported this ad. We are looking into it.");
        }
        ListingReport saved = repository.saveAndFlush(
                ListingReport.file(request.listingId(), reporterId, request.reason(), request.description()));
        return new ReportResponse(saved.getId(), saved.getListingId(), saved.getReason(), saved.getStatus(), saved.getCreatedAt());
    }

    // ---------------------------------------------------------------------------------------------- the administrator

    /** One page of the queue: reports waiting for a decision oldest first, handled ones newest first. */
    public PageResponse<AdminReportView> adminList(ReportCriteria criteria, Pageable pageable) {
        long total = adminRepository.count(criteria);
        List<UUID> ids = adminRepository.ids(criteria, pageable.getPageSize(), pageable.getOffset());
        Map<UUID, ListingReport> byId = repository.findAllById(ids).stream().collect(Collectors.toMap(ListingReport::getId, Function.identity()));
        List<ListingReport> ordered = ids.stream().map(byId::get).toList();   // the order of the query
        return PageResponse.from(new PageImpl<>(views(ordered), pageable, total));
    }

    /**
     * @throws ResourceNotFoundException if there is no such report
     */
    public AdminReportView adminGet(UUID id) {
        return views(List.of(repository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Report", id)))).getFirst();
    }

    /** How many reports about each of these listings still wait for a decision; a listing without any is not in the map. */
    public Map<UUID, Long> unhandledCounts(Collection<UUID> listingIds) {
        if (listingIds.isEmpty()) {
            return Map.of();
        }
        return repository.countByListing(listingIds, ReportStatus.UNHANDLED).stream()
                .collect(Collectors.toMap(ReportRepository.ListingCount::getListingId, ReportRepository.ListingCount::getTotal));
    }

    /**
     * An administrator's decision on a report: take it up, resolve it (optionally taking the listing down), or dismiss it.
     *
     * @throws ResourceNotFoundException if there is no such report
     * @throws FieldValidationException  if the status is {@code OPEN}, a take-down is asked for without a status of {@code RESOLVED} or
     *                                   without a note the seller can read
     * @throws BusinessRuleException     if the report was already handled, or the move is not one of the allowed ones
     */
    @Transactional
    public AdminReportView review(UUID administratorId, UUID id, ReportReviewRequest request) {
        ListingReport report = repository.findWithLockById(id).orElseThrow(() -> new ResourceNotFoundException("Report", id));
        ReportStatus target = request.status();
        checkDecision(report, request);

        Instant now = clock.instant();
        ReportStatus from = report.getStatus();
        boolean removed = false;
        switch (target) {
            case UNDER_REVIEW -> {
                report.startReview(administratorId, now);
                auditLog.record(administratorId, AuditAction.REPORT_REVIEW_STARTED, AuditTarget.REPORT, id, details(report, from, false, request.note()));
            }
            case RESOLVED -> {
                removed = request.removesListing() && listingService.takeDownForReport(administratorId, report.getListingId(), request.note());
                report.resolve(administratorId, now, request.note());
                tellReporter(report, NotificationType.REPORT_RESOLVED, "Thank you for your report",
                        removed ? "We took the ad down." : "We reviewed your report and it is resolved.");
                auditLog.record(administratorId, AuditAction.REPORT_RESOLVED, AuditTarget.REPORT, id, details(report, from, removed, request.note()));
                if (removed) {
                    closeTheOthers(administratorId, report, now, request.note());
                }
            }
            case DISMISSED -> {
                report.dismiss(administratorId, now, request.note());
                tellReporter(report, NotificationType.REPORT_DISMISSED, "We reviewed your report",
                        "We found nothing that breaks the rules, so no action was taken.");
                auditLog.record(administratorId, AuditAction.REPORT_DISMISSED, AuditTarget.REPORT, id, details(report, from, false, request.note()));
            }
            default -> throw new IllegalStateException("checkDecision lets only UNDER_REVIEW, RESOLVED and DISMISSED through.");
        }
        repository.saveAndFlush(report);
        return views(List.of(report)).getFirst();
    }

    // ------------------------------------------------------------------------------------------------------ internals

    private static void checkDecision(ListingReport report, ReportReviewRequest request) {
        ReportStatus target = request.status();
        if (target == ReportStatus.OPEN) {
            throw new FieldValidationException("status", "Choose UNDER_REVIEW, RESOLVED or DISMISSED.");
        }
        if (request.removesListing() && target != ReportStatus.RESOLVED) {
            throw new FieldValidationException("removeListing", "A listing can only be taken down when the report is resolved.");
        }
        if (request.removesListing() && request.note() == null) {
            throw new FieldValidationException("note", "Say why the ad is taken down: the seller reads it.");
        }
        if (request.removesListing() && request.note().codePointCount(0, request.note().length()) > TAKE_DOWN_NOTE_MAX) {
            throw new FieldValidationException("note", "The note can be at most %d characters when the ad is taken down.".formatted(TAKE_DOWN_NOTE_MAX));
        }
        if (report.getStatus().isFinal()) {
            throw new BusinessRuleException("This report was already handled.");
        }
        if (!report.getStatus().next().contains(target)) {
            throw new BusinessRuleException("A report that is %s cannot be moved to %s.".formatted(label(report.getStatus()), label(target)));
        }
    }

    /** The take-down answers every other report about the listing too: the same problem, so the queue does not keep stale entries. */
    private void closeTheOthers(UUID administratorId, ListingReport decided, Instant now, String note) {
        for (ListingReport other : repository.findForUpdateByListingId(decided.getListingId(), ReportStatus.UNHANDLED)) {
            if (other.getId().equals(decided.getId())) {
                continue;
            }
            ReportStatus from = other.getStatus();
            other.resolve(administratorId, now, note);
            tellReporter(other, NotificationType.REPORT_RESOLVED, "Thank you for your report", "We took the ad down.");
            Map<String, Object> details = details(other, from, true, note);
            details.put("closedWithReport", decided.getId().toString());
            auditLog.record(administratorId, AuditAction.REPORT_RESOLVED, AuditTarget.REPORT, other.getId(), details);
        }
    }

    private void tellReporter(ListingReport report, NotificationType type, String title, String body) {
        notifications.notify(report.getReporterId(), type, title, body, NotificationReference.REPORT, report.getId());
    }

    private static Map<String, Object> details(ListingReport report, ReportStatus from, boolean listingRemoved, String note) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("listingId", report.getListingId().toString());
        details.put("from", from.name());
        details.put("to", report.getStatus().name());
        details.put("listingRemoved", listingRemoved);
        if (note != null) {
            details.put("note", note);
        }
        return details;
    }

    private List<AdminReportView> views(List<ListingReport> reports) {
        Map<UUID, Long> counts = unhandledCounts(reports.stream().map(ListingReport::getListingId).distinct().toList());
        return reports.stream()
                .map(report -> new AdminReportView(
                        report.getId(),
                        report.getListingId(),
                        report.getReporterId(),
                        report.getReason(),
                        report.getDescription(),
                        report.getStatus(),
                        report.getReviewedBy(),
                        report.getReviewedAt(),
                        report.getResolutionNote(),
                        report.getCreatedAt(),
                        counts.getOrDefault(report.getListingId(), 0L)))
                .toList();
    }

    private static String label(ReportStatus status) {
        return status.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
    }
}
