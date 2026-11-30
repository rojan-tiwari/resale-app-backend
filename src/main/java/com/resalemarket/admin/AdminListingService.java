package com.resalemarket.admin;

import com.resalemarket.admin.dto.AdminListingResponse;
import com.resalemarket.common.response.PageResponse;
import com.resalemarket.listing.ListingAdminCriteria;
import com.resalemarket.listing.ListingService;
import com.resalemarket.listing.dto.AdminListingView;
import com.resalemarket.user.UserService;
import com.resalemarket.user.dto.AdminUserSummary;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The administrator's list of listings: what the {@code listing} module finds, with who sells each one. Approving, rejecting and
 * taking a listing down are the ordinary status change of the {@code listing} module ({@code PATCH /listings/{id}/status}), which
 * tells the seller and writes the audit trail itself, so there is one path for it and no way around the record.
 */
@Service
@Transactional(readOnly = true)
public class AdminListingService {

    private final ListingService listingService;
    private final UserService userService;

    public AdminListingService(ListingService listingService, UserService userService) {
        this.listingService = listingService;
        this.userService = userService;
    }

    public PageResponse<AdminListingResponse> search(ListingAdminCriteria criteria, Pageable pageable) {
        PageResponse<AdminListingView> found = listingService.adminSearch(criteria, pageable);
        Map<UUID, AdminUserSummary> sellers = userService.adminSummaries(found.content().stream().map(AdminListingView::sellerId).distinct().toList());
        List<AdminListingResponse> rows = found.content().stream().map(view -> AdminListingResponse.of(view, sellers.get(view.sellerId()))).toList();
        return PageResponse.from(new PageImpl<>(rows, pageable, found.totalElements()));
    }
}
