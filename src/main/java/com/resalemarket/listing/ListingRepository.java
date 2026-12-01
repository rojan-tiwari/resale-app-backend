package com.resalemarket.listing;

import com.resalemarket.listing.entity.Listing;
import com.resalemarket.listing.entity.ListingStatus;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ListingRepository extends JpaRepository<Listing, UUID> {

    /**
     * The listing locked for update. Photo changes take this lock so that two uploads at once cannot both count seven photos
     * and add two more.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Listing> findWithLockById(UUID id);

    Page<Listing> findBySellerIdAndStatus(UUID sellerId, ListingStatus status, Pageable pageable);

    Page<Listing> findBySellerIdAndStatusNot(UUID sellerId, ListingStatus status, Pageable pageable);

    /** How many listings each of these sellers has in each status: one grouped query over {@code idx_listings_seller_status}. */
    @Query("select l.sellerId as sellerId, l.status as status, count(l) as total from Listing l where l.sellerId in :sellerIds group by l.sellerId, l.status")
    List<SellerStatusCount> countBySellerAndStatus(@Param("sellerIds") Collection<UUID> sellerIds);

    /** One row of {@link #countBySellerAndStatus}. */
    interface SellerStatusCount {
        UUID getSellerId();

        ListingStatus getStatus();

        long getTotal();
    }

    /** Live listings per category: one grouped query over the partial index {@code idx_listing_public_category}. {@code statuses} is {@link ListingStatus#PUBLIC}. */
    @Query("select l.categoryId as categoryId, count(l) as total from Listing l where l.status in :statuses group by l.categoryId")
    List<CategoryCount> countByCategory(@Param("statuses") Collection<ListingStatus> statuses);

    /** Live listings per subcategory (listings without one are left out). */
    @Query("select l.subcategoryId as categoryId, count(l) as total from Listing l where l.status in :statuses and l.subcategoryId is not null group by l.subcategoryId")
    List<CategoryCount> countBySubcategory(@Param("statuses") Collection<ListingStatus> statuses);

    /** One row of {@link #countByCategory} and {@link #countBySubcategory}. */
    interface CategoryCount {
        Integer getCategoryId();

        long getTotal();
    }

    /** A seller's public listings; {@code statuses} is always {@link ListingStatus#PUBLIC}. */
    Page<Listing> findBySellerIdAndStatusIn(UUID sellerId, Collection<ListingStatus> statuses, Pageable pageable);

    /**
     * Takes every listing of a seller off for good: archived, and the description (which people fill with phone numbers and addresses) emptied.
     * The title stays, because the conversations about the listing are still shown to the other person with it.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Listing l set l.status = com.resalemarket.listing.entity.ListingStatus.ARCHIVED, l.description = '', l.locality = null where l.sellerId = :sellerId")
    int archiveAndBlankAllOf(@Param("sellerId") UUID sellerId);

    /**
     * Counts one view. An atomic statement (not "load, add one, save"), so views that arrive together are all counted and the
     * listing's version, and with it a seller's edit in progress, is left alone.
     */
    @Modifying
    @Query("update Listing l set l.viewCount = l.viewCount + 1 where l.id = :id")
    int incrementViewCount(@Param("id") UUID id);

    /**
     * Public listings in the same category, best match first: the same subcategory, then the same district, then the same
     * province, then the newest. {@code statuses} is always {@link ListingStatus#PUBLIC}; the {@code pageable} only carries the
     * limit. A subcategory of {@code 0} matches nothing.
     */
    @Query("""
            select l from Listing l
            where l.status in :statuses and l.id <> :excludeId and l.categoryId = :categoryId
            order by case when l.subcategoryId = :subcategoryId then 0 else 1 end,
                     case when l.districtId = :districtId then 0 when l.provinceId = :provinceId then 1 else 2 end,
                     l.publishedAt desc, l.id
            """)
    List<Listing> findSimilar(
            @Param("statuses") Collection<ListingStatus> statuses,
            @Param("excludeId") UUID excludeId,
            @Param("categoryId") Integer categoryId,
            @Param("subcategoryId") Integer subcategoryId,
            @Param("districtId") Integer districtId,
            @Param("provinceId") Integer provinceId,
            Pageable pageable);
}
