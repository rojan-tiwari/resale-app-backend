package com.resalemarket.admin;

import com.resalemarket.admin.dto.AdminListingResponse;
import com.resalemarket.common.config.OpenApiConfig;
import com.resalemarket.common.response.PageResponse;
import com.resalemarket.listing.ListingAdminCriteria;
import com.resalemarket.listing.entity.ListingStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Listing management for administrators. Closed to everybody else by URL and by role; responses are never cached. */
@RestController
@RequestMapping("/api/v1/admin/listings")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Admin", description = "Moderation and administration (administrators only)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class AdminListingController {

    private final AdminListingService listings;

    public AdminListingController(AdminListingService listings) {
        this.listings = listings;
    }

    @GetMapping
    @Operation(
            summary = "Listings in every status",
            description = "Paginated (only `page` and `size` are used). Newest first; with `status=PENDING_REVIEW` the oldest first, so the "
                    + "review queue is worked in the order it arrived. `query` matches part of a title or a whole listing id. To approve, reject or "
                    + "take a listing down use `PATCH /listings/{id}/status`: the seller is told and the action is audited there.")
    @ApiResponse(responseCode = "403", description = "The caller is not an administrator (FORBIDDEN)")
    public ResponseEntity<PageResponse<AdminListingResponse>> list(
            @Parameter(description = "Only listings in this status") @RequestParam(required = false) ListingStatus status,
            @Parameter(description = "Part of a title, or a listing id") @RequestParam(required = false) String query,
            @Parameter(description = "Only this member's listings") @RequestParam(required = false) UUID sellerId,
            Pageable pageable) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(listings.search(new ListingAdminCriteria(status, query, sellerId), pageable));
    }
}
