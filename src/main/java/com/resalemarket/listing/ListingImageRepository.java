package com.resalemarket.listing;

import com.resalemarket.listing.entity.ListingImage;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ListingImageRepository extends JpaRepository<ListingImage, UUID> {

    List<ListingImage> findByListingIdOrderBySortOrderAsc(UUID listingId);

    /** The main photos of many listings in one query (for a page of cards). */
    List<ListingImage> findByListingIdInAndPrimaryTrue(Collection<UUID> listingIds);

    Optional<ListingImage> findByIdAndListingId(UUID id, UUID listingId);

    long countByListingId(UUID listingId);

    /** The storage keys of every photo of every listing of one seller. */
    @Query("select i.storageKey from ListingImage i where i.listingId in (select l.id from Listing l where l.sellerId = :sellerId)")
    List<String> findStorageKeysBySeller(@Param("sellerId") UUID sellerId);

    @Modifying
    @Query("delete from ListingImage i where i.listingId in (select l.id from Listing l where l.sellerId = :sellerId)")
    int deleteAllOfSeller(@Param("sellerId") UUID sellerId);
}
