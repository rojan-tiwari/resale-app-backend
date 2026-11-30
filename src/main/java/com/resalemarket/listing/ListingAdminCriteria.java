package com.resalemarket.listing;

import com.resalemarket.listing.entity.ListingStatus;
import java.util.UUID;

/**
 * What an administrator may narrow the list of listings by; every part is optional.
 *
 * @param status   only listings in this status
 * @param query    part of the title, or the whole id of a listing
 * @param sellerId only this member's listings
 */
public record ListingAdminCriteria(ListingStatus status, String query, UUID sellerId) {

    public ListingAdminCriteria {
        query = query == null || query.isBlank() ? null : query.strip();
    }
}
