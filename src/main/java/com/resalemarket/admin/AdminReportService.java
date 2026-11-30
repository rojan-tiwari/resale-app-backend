package com.resalemarket.admin;

import com.resalemarket.admin.dto.AdminListingResponse;
import com.resalemarket.admin.dto.AdminReportResponse;
import com.resalemarket.common.response.PageResponse;
import com.resalemarket.listing.ListingService;
import com.resalemarket.listing.dto.AdminListingView;
import com.resalemarket.report.ReportCriteria;
import com.resalemarket.report.ReportService;
import com.resalemarket.report.dto.AdminReportView;
import com.resalemarket.report.dto.ReportReviewRequest;
import com.resalemarket.user.UserService;
import com.resalemarket.user.dto.AdminUserSummary;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The report queue for administrators: what the {@code report} module holds, with the people and the listing each report is about named,
 * so one screen is enough to decide. The decisions themselves (and their audit records and notifications) are the {@code report}
 * module's one transaction.
 */
@Service
@Transactional(readOnly = true)
public class AdminReportService {

    private final ReportService reportService;
    private final ListingService listingService;
    private final UserService userService;

    public AdminReportService(ReportService reportService, ListingService listingService, UserService userService) {
        this.reportService = reportService;
        this.listingService = listingService;
        this.userService = userService;
    }

    public PageResponse<AdminReportResponse> list(ReportCriteria criteria, Pageable pageable) {
        PageResponse<AdminReportView> found = reportService.adminList(criteria, pageable);
        return PageResponse.from(new PageImpl<>(compose(found.content()), pageable, found.totalElements()));
    }

    public AdminReportResponse get(UUID id) {
        return compose(List.of(reportService.adminGet(id))).getFirst();
    }

    @Transactional
    public AdminReportResponse review(UUID administratorId, UUID id, ReportReviewRequest request) {
        return compose(List.of(reportService.review(administratorId, id, request))).getFirst();
    }

    private List<AdminReportResponse> compose(List<AdminReportView> reports) {
        if (reports.isEmpty()) {
            return List.of();
        }
        Map<UUID, AdminListingView> listings = listingService.adminViews(reports.stream().map(AdminReportView::listingId).distinct().toList());
        Set<UUID> people = new HashSet<>();
        reports.forEach(report -> {
            people.add(report.reporterId());
            if (report.reviewedBy() != null) {
                people.add(report.reviewedBy());
            }
        });
        listings.values().forEach(view -> people.add(view.sellerId()));
        Map<UUID, AdminUserSummary> names = userService.adminSummaries(people);

        List<AdminReportResponse> rows = new ArrayList<>();
        for (AdminReportView report : reports) {
            AdminListingView view = listings.get(report.listingId());
            AdminListingResponse listing = view == null ? null : AdminListingResponse.of(view, names.get(view.sellerId()), report.unhandledOnListing());
            rows.add(AdminReportResponse.of(report, names.get(report.reporterId()), report.reviewedBy() == null ? null : names.get(report.reviewedBy()), listing));
        }
        return rows;
    }
}
