package com.resalemarket.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.resalemarket.audit.AuditAction;
import com.resalemarket.audit.AuditLogService;
import com.resalemarket.audit.AuditTarget;
import com.resalemarket.common.exception.BusinessRuleException;
import com.resalemarket.common.exception.ConflictException;
import com.resalemarket.common.exception.FieldValidationException;
import com.resalemarket.common.exception.ResourceNotFoundException;
import com.resalemarket.common.exception.UnauthorizedException;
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
import com.resalemarket.support.MutableClock;
import com.resalemarket.user.UserService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

/** What a member may report and what an administrator may decide, without a database. */
@ExtendWith(MockitoExtension.class)
class ReportServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-30T10:00:00Z");

    @Mock
    private ReportRepository repository;

    @Mock
    private ReportAdminRepository adminRepository;

    @Mock
    private ListingService listingService;

    @Mock
    private UserService userService;

    @Mock
    private NotificationService notifications;

    @Mock
    private AuditLogService auditLog;

    private final MutableClock clock = new MutableClock(NOW);
    private final UUID reporter = UUID.randomUUID();
    private final UUID seller = UUID.randomUUID();
    private final UUID listing = UUID.randomUUID();
    private final UUID administrator = UUID.randomUUID();
    private ReportService service;

    @BeforeEach
    void setUp() {
        service = new ReportService(repository, adminRepository, listingService, userService, notifications, auditLog, clock);
    }

    private ListingReport stored(UUID reportedBy, ReportStatus status) {
        ListingReport report = ListingReport.file(listing, reportedBy, ReportReason.SCAM_FRAUD, "Asks for money in advance");
        ReflectionTestUtils.setField(report, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(report, "status", status);
        ReflectionTestUtils.setField(report, "createdAt", NOW.minusSeconds(600));
        return report;
    }

    private void saveReturnsTheReport() {
        when(repository.saveAndFlush(any(ListingReport.class))).thenAnswer(call -> {
            ListingReport saved = call.getArgument(0);
            if (saved.getId() == null) {
                ReflectionTestUtils.setField(saved, "id", UUID.randomUUID());
                ReflectionTestUtils.setField(saved, "createdAt", NOW);
            }
            return saved;
        });
    }

    // --- filing --------------------------------------------------------------------------------------------------------

    @Test
    void aMemberReportsALiveListingOfSomebodyElse() {
        when(listingService.requireLiveSeller(listing)).thenReturn(seller);
        saveReturnsTheReport();

        ReportResponse filed = service.file(reporter, new ReportRequest(listing, ReportReason.SPAM, "  Same ad posted five times "));

        ArgumentCaptor<ListingReport> saved = ArgumentCaptor.forClass(ListingReport.class);
        verify(repository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getListingId()).isEqualTo(listing);
        assertThat(saved.getValue().getReporterId()).isEqualTo(reporter);
        assertThat(saved.getValue().getReason()).isEqualTo(ReportReason.SPAM);
        assertThat(saved.getValue().getDescription()).isEqualTo("Same ad posted five times");
        assertThat(saved.getValue().getStatus()).isEqualTo(ReportStatus.OPEN);
        verify(userService).requireActive(reporter);
        assertThat(filed.status()).isEqualTo(ReportStatus.OPEN);
        assertThat(filed.listingId()).isEqualTo(listing);
    }

    @Test
    void aDescriptionIsOptionalExceptForOther() {
        when(listingService.requireLiveSeller(listing)).thenReturn(seller);
        saveReturnsTheReport();

        assertThat(service.file(reporter, new ReportRequest(listing, ReportReason.DUPLICATE, "   ")).reason()).isEqualTo(ReportReason.DUPLICATE);
        assertThatThrownBy(() -> service.file(reporter, new ReportRequest(listing, ReportReason.OTHER, null)))
                .isInstanceOfSatisfying(FieldValidationException.class, ex -> assertThat(ex.getViolations().get(0).field()).isEqualTo("description"));
        assertThat(service.file(reporter, new ReportRequest(listing, ReportReason.OTHER, "Not what the title says")).reason()).isEqualTo(ReportReason.OTHER);
    }

    @Test
    void aMemberCannotReportTheirOwnListing() {
        when(listingService.requireLiveSeller(listing)).thenReturn(reporter);

        assertThatThrownBy(() -> service.file(reporter, new ReportRequest(listing, ReportReason.SPAM, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("own ad");

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void aListingThatIsNotLiveCannotBeReported() {
        when(listingService.requireLiveSeller(listing)).thenThrow(new ResourceNotFoundException("Listing", listing));

        assertThatThrownBy(() -> service.file(reporter, new ReportRequest(listing, ReportReason.SPAM, null))).isInstanceOf(ResourceNotFoundException.class);

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void aSuspendedAccountWithAStillValidTokenCannotReport() {
        org.mockito.Mockito.doThrow(new UnauthorizedException("ended")).when(userService).requireActive(reporter);

        assertThatThrownBy(() -> service.file(reporter, new ReportRequest(listing, ReportReason.SPAM, null))).isInstanceOf(UnauthorizedException.class);

        verifyNoInteractions(listingService, repository);
    }

    @Test
    void aSecondUnhandledReportOfTheSameListingIsAConflict() {
        when(listingService.requireLiveSeller(listing)).thenReturn(seller);
        when(repository.existsByListingIdAndReporterIdAndStatusIn(listing, reporter, ReportStatus.UNHANDLED)).thenReturn(true);

        assertThatThrownBy(() -> service.file(reporter, new ReportRequest(listing, ReportReason.SPAM, null)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already reported");

        verify(repository, never()).saveAndFlush(any());
    }

    // --- deciding ------------------------------------------------------------------------------------------------------

    @Test
    void takingAReportUpMarksItAndTellsNobody() {
        ListingReport report = stored(reporter, ReportStatus.OPEN);
        when(repository.findWithLockById(report.getId())).thenReturn(Optional.of(report));
        saveReturnsTheReport();

        service.review(administrator, report.getId(), new ReportReviewRequest(ReportStatus.UNDER_REVIEW, null, null));

        assertThat(report.getStatus()).isEqualTo(ReportStatus.UNDER_REVIEW);
        assertThat(report.getReviewedBy()).isEqualTo(administrator);
        assertThat(report.getReviewedAt()).isEqualTo(NOW);
        verifyNoInteractions(notifications, listingService);
        verify(auditLog).record(eq(administrator), eq(AuditAction.REPORT_REVIEW_STARTED), eq(AuditTarget.REPORT), eq(report.getId()), anyMap());
    }

    @Test
    void resolvingWithoutATakeDownThanksTheReporterAndLeavesTheListingAlone() {
        ListingReport report = stored(reporter, ReportStatus.UNDER_REVIEW);
        when(repository.findWithLockById(report.getId())).thenReturn(Optional.of(report));
        saveReturnsTheReport();

        service.review(administrator, report.getId(), new ReportReviewRequest(ReportStatus.RESOLVED, "Seller fixed the description", false));

        assertThat(report.getStatus()).isEqualTo(ReportStatus.RESOLVED);
        assertThat(report.getResolutionNote()).isEqualTo("Seller fixed the description");
        verify(listingService, never()).takeDownForReport(any(), any(), any());
        verify(notifications).notify(reporter, NotificationType.REPORT_RESOLVED, "Thank you for your report",
                "We reviewed your report and it is resolved.", NotificationReference.REPORT, report.getId());
        ArgumentCaptor<Map<String, Object>> details = ArgumentCaptor.captor();
        verify(auditLog).record(eq(administrator), eq(AuditAction.REPORT_RESOLVED), eq(AuditTarget.REPORT), eq(report.getId()), details.capture());
        assertThat(details.getValue()).containsEntry("listingRemoved", false).containsEntry("from", "UNDER_REVIEW").containsEntry("to", "RESOLVED")
                .containsEntry("note", "Seller fixed the description").containsEntry("listingId", listing.toString());
    }

    @Test
    void resolvingWithATakeDownRejectsTheListingWithTheNoteAndClosesTheOtherReports() {
        ListingReport decided = stored(reporter, ReportStatus.OPEN);
        UUID otherReporter = UUID.randomUUID();
        ListingReport other = stored(otherReporter, ReportStatus.OPEN);
        ListingReport alsoUnderReview = stored(UUID.randomUUID(), ReportStatus.UNDER_REVIEW);
        when(repository.findWithLockById(decided.getId())).thenReturn(Optional.of(decided));
        when(listingService.takeDownForReport(administrator, listing, "Photos are not the item")).thenReturn(true);
        when(repository.findForUpdateByListingId(listing, ReportStatus.UNHANDLED)).thenReturn(List.of(decided, other, alsoUnderReview));
        saveReturnsTheReport();

        service.review(administrator, decided.getId(), new ReportReviewRequest(ReportStatus.RESOLVED, "Photos are not the item", true));

        verify(listingService).takeDownForReport(administrator, listing, "Photos are not the item");
        assertThat(decided.getStatus()).isEqualTo(ReportStatus.RESOLVED);
        assertThat(other.getStatus()).isEqualTo(ReportStatus.RESOLVED);
        assertThat(other.getReviewedBy()).isEqualTo(administrator);
        assertThat(alsoUnderReview.getStatus()).isEqualTo(ReportStatus.RESOLVED);
        verify(notifications).notify(reporter, NotificationType.REPORT_RESOLVED, "Thank you for your report", "We took the ad down.", NotificationReference.REPORT, decided.getId());
        verify(notifications).notify(otherReporter, NotificationType.REPORT_RESOLVED, "Thank you for your report", "We took the ad down.", NotificationReference.REPORT, other.getId());
        verify(notifications, org.mockito.Mockito.times(3)).notify(any(), eq(NotificationType.REPORT_RESOLVED), any(), any(), eq(NotificationReference.REPORT), any());
        ArgumentCaptor<Map<String, Object>> details = ArgumentCaptor.captor();
        verify(auditLog, org.mockito.Mockito.times(3)).record(eq(administrator), eq(AuditAction.REPORT_RESOLVED), eq(AuditTarget.REPORT), any(), details.capture());
        assertThat(details.getAllValues()).allSatisfy(d -> assertThat(d).containsEntry("listingRemoved", true));
        assertThat(details.getAllValues().stream().filter(d -> d.containsKey("closedWithReport")).count()).isEqualTo(2);
    }

    @Test
    void whenThereIsNothingLeftToTakeDownTheReportIsStillResolvedAndTheOthersAreLeftAlone() {
        ListingReport report = stored(reporter, ReportStatus.OPEN);
        when(repository.findWithLockById(report.getId())).thenReturn(Optional.of(report));
        when(listingService.takeDownForReport(administrator, listing, "Gone already")).thenReturn(false);
        saveReturnsTheReport();

        service.review(administrator, report.getId(), new ReportReviewRequest(ReportStatus.RESOLVED, "Gone already", true));

        assertThat(report.getStatus()).isEqualTo(ReportStatus.RESOLVED);
        verify(repository, never()).findForUpdateByListingId(any(), any());
        verify(notifications).notify(reporter, NotificationType.REPORT_RESOLVED, "Thank you for your report",
                "We reviewed your report and it is resolved.", NotificationReference.REPORT, report.getId());
    }

    @Test
    void dismissingTellsTheReporterNothingWasFoundAndKeepsTheNoteInternal() {
        ListingReport report = stored(reporter, ReportStatus.OPEN);
        when(repository.findWithLockById(report.getId())).thenReturn(Optional.of(report));
        saveReturnsTheReport();

        service.review(administrator, report.getId(), new ReportReviewRequest(ReportStatus.DISMISSED, "Seller is a verified shop", null));

        assertThat(report.getStatus()).isEqualTo(ReportStatus.DISMISSED);
        assertThat(report.getResolutionNote()).isEqualTo("Seller is a verified shop");
        verify(notifications).notify(reporter, NotificationType.REPORT_DISMISSED, "We reviewed your report",
                "We found nothing that breaks the rules, so no action was taken.", NotificationReference.REPORT, report.getId());
        verify(auditLog).record(eq(administrator), eq(AuditAction.REPORT_DISMISSED), eq(AuditTarget.REPORT), eq(report.getId()), anyMap());
        verifyNoInteractions(listingService);
    }

    @Test
    void aHandledReportIsFinal() {
        for (ReportStatus finished : List.of(ReportStatus.RESOLVED, ReportStatus.DISMISSED)) {
            ListingReport report = stored(reporter, finished);
            when(repository.findWithLockById(report.getId())).thenReturn(Optional.of(report));

            assertThatThrownBy(() -> service.review(administrator, report.getId(), new ReportReviewRequest(ReportStatus.RESOLVED, null, null)))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessageContaining("already handled");
            assertThat(report.getStatus()).isEqualTo(finished);
        }
        verifyNoInteractions(notifications, auditLog, listingService);
    }

    @Test
    void aReportUnderReviewCannotGoBackToBeingTakenUpAgain() {
        ListingReport report = stored(reporter, ReportStatus.UNDER_REVIEW);
        when(repository.findWithLockById(report.getId())).thenReturn(Optional.of(report));

        assertThatThrownBy(() -> service.review(administrator, report.getId(), new ReportReviewRequest(ReportStatus.UNDER_REVIEW, null, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("under review");
    }

    @Test
    void openIsNotADecision() {
        ListingReport report = stored(reporter, ReportStatus.OPEN);
        when(repository.findWithLockById(report.getId())).thenReturn(Optional.of(report));

        assertThatThrownBy(() -> service.review(administrator, report.getId(), new ReportReviewRequest(ReportStatus.OPEN, null, null)))
                .isInstanceOfSatisfying(FieldValidationException.class, ex -> assertThat(ex.getViolations().get(0).field()).isEqualTo("status"));
    }

    @Test
    void aTakeDownNeedsResolvedAndANoteTheSellerCanRead() {
        ListingReport report = stored(reporter, ReportStatus.OPEN);
        when(repository.findWithLockById(report.getId())).thenReturn(Optional.of(report));

        assertThatThrownBy(() -> service.review(administrator, report.getId(), new ReportReviewRequest(ReportStatus.DISMISSED, "No", true)))
                .isInstanceOfSatisfying(FieldValidationException.class, ex -> assertThat(ex.getViolations().get(0).field()).isEqualTo("removeListing"));
        assertThatThrownBy(() -> service.review(administrator, report.getId(), new ReportReviewRequest(ReportStatus.RESOLVED, null, true)))
                .isInstanceOfSatisfying(FieldValidationException.class, ex -> assertThat(ex.getViolations().get(0).field()).isEqualTo("note"));
        assertThatThrownBy(() -> service.review(administrator, report.getId(), new ReportReviewRequest(ReportStatus.RESOLVED, "x".repeat(501), true)))
                .isInstanceOfSatisfying(FieldValidationException.class, ex -> assertThat(ex.getViolations().get(0).field()).isEqualTo("note"));

        verifyNoInteractions(listingService, notifications, auditLog);
        assertThat(report.getStatus()).isEqualTo(ReportStatus.OPEN);
    }

    @Test
    void aNoteOfFiveHundredCharactersIsEnoughForATakeDown() {
        ListingReport report = stored(reporter, ReportStatus.OPEN);
        String note = "n".repeat(500);
        when(repository.findWithLockById(report.getId())).thenReturn(Optional.of(report));
        when(listingService.takeDownForReport(administrator, listing, note)).thenReturn(true);
        when(repository.findForUpdateByListingId(listing, ReportStatus.UNHANDLED)).thenReturn(List.of(report));
        saveReturnsTheReport();

        service.review(administrator, report.getId(), new ReportReviewRequest(ReportStatus.RESOLVED, note, true));

        assertThat(report.getStatus()).isEqualTo(ReportStatus.RESOLVED);
    }

    @Test
    void anUnknownReportIsNotFound() {
        UUID id = UUID.randomUUID();
        when(repository.findWithLockById(id)).thenReturn(Optional.empty());
        when(repository.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.review(administrator, id, new ReportReviewRequest(ReportStatus.DISMISSED, null, null))).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.adminGet(id)).isInstanceOf(ResourceNotFoundException.class);
    }

    // --- the queue -----------------------------------------------------------------------------------------------------

    @Test
    void theQueueKeepsTheOrderOfTheQueryAndCountsWhatWaitsOnEachListing() {
        ListingReport first = stored(reporter, ReportStatus.OPEN);
        ListingReport second = stored(UUID.randomUUID(), ReportStatus.OPEN);
        ReportCriteria criteria = new ReportCriteria(ReportStatus.OPEN, null, null);
        when(adminRepository.count(criteria)).thenReturn(9L);
        when(adminRepository.ids(criteria, 2, 2L)).thenReturn(List.of(second.getId(), first.getId()));
        when(repository.findAllById(List.of(second.getId(), first.getId()))).thenReturn(List.of(first, second));
        ReportRepository.ListingCount count = org.mockito.Mockito.mock(ReportRepository.ListingCount.class);
        when(count.getListingId()).thenReturn(listing);
        when(count.getTotal()).thenReturn(2L);
        when(repository.countByListing(List.of(listing), ReportStatus.UNHANDLED)).thenReturn(List.of(count));

        var page = service.adminList(criteria, PageRequest.of(1, 2));

        assertThat(page.totalElements()).isEqualTo(9);
        assertThat(page.content()).extracting(AdminReportView::id).containsExactly(second.getId(), first.getId());
        assertThat(page.content()).extracting(AdminReportView::unhandledOnListing).containsExactly(2L, 2L);
    }

    @Test
    void aListingWithNoWaitingReportsIsNotInTheCounts() {
        assertThat(service.unhandledCounts(List.of())).isEmpty();
        when(repository.countByListing(List.of(listing), ReportStatus.UNHANDLED)).thenReturn(List.of());

        assertThat(service.unhandledCounts(List.of(listing))).isEmpty();
    }
}
