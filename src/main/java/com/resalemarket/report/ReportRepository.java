package com.resalemarket.report;

import com.resalemarket.report.entity.ListingReport;
import com.resalemarket.report.entity.ReportStatus;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReportRepository extends JpaRepository<ListingReport, UUID> {

    /** Locked until the end of the transaction, so two administrators deciding on one report are handled one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<ListingReport> findWithLockById(UUID id);

    boolean existsByListingIdAndReporterIdAndStatusIn(UUID listingId, UUID reporterId, Collection<ReportStatus> statuses);

    /** Every unhandled report about a listing, locked, oldest first: what a take-down closes together. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ListingReport r where r.listingId = :listingId and r.status in :statuses order by r.createdAt, r.id")
    List<ListingReport> findForUpdateByListingId(@Param("listingId") UUID listingId, @Param("statuses") Collection<ReportStatus> statuses);

    /** How many reports about each of these listings wait for a decision: one grouped query over {@code idx_listing_reports_listing}. */
    @Query("select r.listingId as listingId, count(r) as total from ListingReport r where r.listingId in :listingIds and r.status in :statuses group by r.listingId")
    List<ListingCount> countByListing(@Param("listingIds") Collection<UUID> listingIds, @Param("statuses") Collection<ReportStatus> statuses);

    /** One row of {@link #countByListing}. */
    interface ListingCount {
        UUID getListingId();

        long getTotal();
    }

    long countByStatusIn(Collection<ReportStatus> statuses);
}
