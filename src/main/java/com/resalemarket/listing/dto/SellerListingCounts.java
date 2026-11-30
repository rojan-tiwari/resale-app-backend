package com.resalemarket.listing.dto;

/**
 * How many listings a seller has.
 *
 * @param live  listings the public can see ({@code ACTIVE} or {@code RESERVED})
 * @param total all listings, whatever their status
 */
public record SellerListingCounts(long live, long total) {
}
