package com.resalemarket.listing;

import com.resalemarket.audit.AuditAction;
import com.resalemarket.audit.AuditLogService;
import com.resalemarket.audit.AuditTarget;
import com.resalemarket.category.CategoryService;
import com.resalemarket.common.exception.BusinessRuleException;
import com.resalemarket.common.exception.FieldValidationException;
import com.resalemarket.common.exception.ForbiddenException;
import com.resalemarket.common.exception.ResourceNotFoundException;
import com.resalemarket.common.response.PageResponse;
import com.resalemarket.listing.dto.AdminListingView;
import com.resalemarket.listing.dto.ListingRequest;
import com.resalemarket.listing.dto.ListingResponse;
import com.resalemarket.listing.dto.ListingStatusRequest;
import com.resalemarket.listing.dto.ListingSummaryResponse;
import com.resalemarket.listing.dto.SellerListingCounts;
import com.resalemarket.listing.entity.Listing;
import com.resalemarket.listing.entity.ListingDetails;
import com.resalemarket.listing.entity.ListingStatus;
import com.resalemarket.location.LocationService;
import com.resalemarket.notification.NotificationService;
import com.resalemarket.notification.entity.NotificationReference;
import com.resalemarket.notification.entity.NotificationType;
import com.resalemarket.user.UserService;
import java.time.Clock;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creating, editing, publishing and reading listings. Photos are in {@link ListingImageService}.
 *
 * <p>Every change starts from {@link ListingAccess}, which answers 404 for a listing the caller may not see and 403 for one they
 * may see but not change, and ends with the move being checked against {@link ListingStatusPolicy}. Nothing here trusts the web
 * app: the buttons it shows come from {@code allowedStatuses}, but the server checks again on every call.
 */
@Service
@Transactional(readOnly = true)
public class ListingService {

    /** Own listings and a seller's page come newest first. The client's {@code sort} is ignored: only fixed orders are safe to index. */
    private static final Sort NEWEST_CREATED = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"));
    private static final Sort NEWEST_PUBLISHED = Sort.by(Sort.Order.desc("publishedAt"), Sort.Order.asc("id"));

    private final ListingRepository repository;
    private final ListingImageRepository imageRepository;
    private final ListingAccess access;
    private final ListingResponses responses;
    private final CategoryService categoryService;
    private final LocationService locationService;
    private final UserService userService;
    private final NotificationService notificationService;
    private final AuditLogService auditLog;
    private final ListingAdminRepository adminRepository;
    private final ListingProperties properties;
    private final Clock clock;

    public ListingService(
            ListingRepository repository,
            ListingImageRepository imageRepository,
            ListingAccess access,
            ListingResponses responses,
            CategoryService categoryService,
            LocationService locationService,
            UserService userService,
            NotificationService notificationService,
            AuditLogService auditLog,
            ListingAdminRepository adminRepository,
            ListingProperties properties,
            Clock clock) {
        this.repository = repository;
        this.imageRepository = imageRepository;
        this.access = access;
        this.responses = responses;
        this.categoryService = categoryService;
        this.locationService = locationService;
        this.userService = userService;
        this.notificationService = notificationService;
        this.auditLog = auditLog;
        this.adminRepository = adminRepository;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Creates a <b>draft</b>. Publishing is a separate step because a listing needs a photo first, and photos are uploaded to a
     * listing that already exists.
     *
     * @throws FieldValidationException if the category or the place does not fit together
     */
    @Transactional
    public ListingResponse create(Viewer viewer, ListingRequest request) {
        userService.requireActive(viewer.userId());
        ListingDetails details = validated(request);
        Listing listing = repository.saveAndFlush(Listing.draft(viewer.userId(), details));
        return responses.detail(listing, viewer);
    }

    /**
     * Replaces the content of one of the caller's listings.
     *
     * @throws BusinessRuleException if the listing is in a status that is frozen (under review, sold, rejected, removed)
     */
    @Transactional
    public ListingResponse update(UUID id, Viewer viewer, ListingRequest request) {
        Listing listing = access.owned(id, viewer);
        if (!listing.getStatus().isEditable()) {
            throw new BusinessRuleException(frozenMessage(listing, viewer, "edited"));
        }
        userService.requireActive(viewer.userId());
        listing.edit(validated(request));
        // Flushed here so a concurrent edit (optimistic lock) fails inside this call and the database timestamps are read back.
        repository.saveAndFlush(listing);
        return responses.detail(listing, viewer);
    }

    /** Archives every listing of a seller and empties their descriptions (when the seller's account is deleted). Returns how many there were. */
    @Transactional
    public int archiveAndBlankAllOf(UUID sellerId) {
        return repository.archiveAndBlankAllOf(sellerId);
    }

    /**
     * Moves a listing to another status after checking the move against the state machine for this caller.
     *
     * @throws BusinessRuleException    if the move is not allowed to this caller from the current status, or a photo is missing
     * @throws FieldValidationException if a rejection comes without a reason
     * @throws ForbiddenException       if the caller can see the listing but is neither its seller nor an administrator
     */
    @Transactional
    public ListingResponse changeStatus(UUID id, Viewer viewer, ListingStatusRequest request) {
        Listing listing = access.visible(id, viewer);
        applyStatus(listing, viewer, request.status(), request.reason());
        return responses.detail(listing, viewer);
    }

    /** "Delete" is archiving: the listing disappears from the public pages and stays in the database. Archiving twice is fine. */
    @Transactional
    public void archive(UUID id, Viewer viewer) {
        Listing listing = access.visible(id, viewer);
        if (listing.getStatus() == ListingStatus.ARCHIVED) {
            return;   // only its seller and administrators can see an archived listing, so this is theirs to repeat
        }
        applyStatus(listing, viewer, ListingStatus.ARCHIVED, null);
    }

    /**
     * One listing. The seller and administrators see it in every status; everyone else only while it is live. A visit by anyone
     * but the seller or an administrator counts as a view.
     */
    @Transactional
    public ListingResponse get(UUID id, Viewer viewer) {
        Listing listing = access.visible(id, viewer);
        long views = listing.getViewCount();
        if (listing.getStatus().isPublic() && !viewer.owns(listing) && !viewer.admin()) {
            repository.incrementViewCount(id);
            views++;
        }
        return responses.detail(listing, viewer, views);
    }

    /** The caller's own listings, newest first. Archived ones are left out unless {@code status} asks for them. */
    public PageResponse<ListingSummaryResponse> mine(Viewer viewer, ListingStatus status, Pageable pageable) {
        Pageable page = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), NEWEST_CREATED);
        Page<Listing> found = status == null
                ? repository.findBySellerIdAndStatusNot(viewer.userId(), ListingStatus.ARCHIVED, page)
                : repository.findBySellerIdAndStatus(viewer.userId(), status, page);
        return summaries(found, page);
    }

    /**
     * A member's live listings, newest first.
     *
     * @throws com.resalemarket.common.exception.ResourceNotFoundException if the account is unknown, suspended or deleted
     */
    public PageResponse<ListingSummaryResponse> sellerListings(UUID sellerId, Pageable pageable) {
        userService.getPublicProfile(sellerId);
        Pageable page = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), NEWEST_PUBLISHED);
        return summaries(repository.findBySellerIdAndStatusIn(sellerId, ListingStatus.PUBLIC, page), page);
    }

    /** Live listings like this one (same category; the same subcategory and place first), at most {@code limit}. */
    public List<ListingSummaryResponse> similar(UUID id, Viewer viewer, int limit) {
        Listing base = access.visible(id, viewer);
        List<Listing> found = repository.findSimilar(
                ListingStatus.PUBLIC,
                base.getId(),
                base.getCategoryId(),
                base.getSubcategoryId() == null ? 0 : base.getSubcategoryId(),
                base.getDistrictId(),
                base.getProvinceId(),
                PageRequest.of(0, limit));
        return responses.summaries(found);
    }

    /**
     * One page of listings for the administrator's list: any status, newest first (the review queue oldest first). Only {@code page} and
     * {@code size} of the pageable are used.
     */
    public PageResponse<AdminListingView> adminSearch(ListingAdminCriteria criteria, Pageable pageable) {
        long total = adminRepository.count(criteria);
        List<UUID> ids = adminRepository.ids(criteria, pageable.getPageSize(), pageable.getOffset());
        Map<UUID, Listing> byId = repository.findAllById(ids).stream().collect(Collectors.toMap(Listing::getId, Function.identity()));
        List<Listing> ordered = ids.stream().map(byId::get).toList();          // the order of the query
        List<AdminListingView> rows = new java.util.ArrayList<>();
        List<ListingSummaryResponse> cards = responses.summaries(ordered);
        for (int i = 0; i < ordered.size(); i++) {
            rows.add(new AdminListingView(cards.get(i), ordered.get(i).getSellerId(), ordered.get(i).getRejectionReason()));
        }
        return PageResponse.from(new PageImpl<>(rows, pageable, total));
    }

    /**
     * The cards of these listings whatever their status, with who sells each and why it was rejected, keyed by id; unknown ids are left
     * out. For the administrator's screens (the reports queue shows the listing each report is about).
     */
    public Map<UUID, AdminListingView> adminViews(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<Listing> found = repository.findAllById(ids);
        List<ListingSummaryResponse> cards = responses.summaries(found);
        Map<UUID, AdminListingView> views = new java.util.HashMap<>();
        for (int i = 0; i < found.size(); i++) {
            views.put(found.get(i).getId(), new AdminListingView(cards.get(i), found.get(i).getSellerId(), found.get(i).getRejectionReason()));
        }
        return views;
    }

    /**
     * Takes down a listing because a report about it was upheld: the listing is rejected with the reason, the seller is told, and the
     * action is audited (the ordinary moderation path). A listing that is no longer live or waiting for review (the seller withdrew it,
     * it was sold, someone else took it down) has nothing left to take down.
     *
     * @return {@code true} if the listing was rejected now, {@code false} if there was nothing to take down
     * @throws BusinessRuleException if the listing is the administrator's own
     */
    @Transactional
    public boolean takeDownForReport(UUID administratorId, UUID listingId, String reason) {
        Listing listing = repository.findWithLockById(listingId).orElse(null);
        if (listing == null || !(listing.getStatus().isPublic() || listing.getStatus() == ListingStatus.PENDING_REVIEW)) {
            return false;
        }
        if (listing.isOwnedBy(administratorId)) {
            throw new BusinessRuleException("This is your own listing: archive it from your ads instead of resolving the report with a take-down.");
        }
        applyStatus(listing, new Viewer(administratorId, true), ListingStatus.REJECTED, reason);
        return true;
    }

    // ----------------------------------------------------------------------- for other modules (favourites, discovery)

    /**
     * Makes sure a listing is live and its seller is in good standing, i.e. that a visitor could open it.
     *
     * @throws ResourceNotFoundException if it is not (the same answer as for an unknown id)
     */
    public void requireLive(UUID id) {
        requireLiveSeller(id);
    }

    /**
     * Like {@link #requireLive}, and says who is selling it: what a buyer who wants to write to the seller needs.
     *
     * @return the id of the seller
     * @throws ResourceNotFoundException if the listing is not live or its seller is not in good standing (the same answer as for an unknown id)
     */
    public UUID requireLiveSeller(UUID id) {
        Listing listing = repository.findById(id).filter(found -> found.getStatus().isPublic())
                .orElseThrow(() -> new ResourceNotFoundException("Listing", id));
        if (!userService.isActive(listing.getSellerId())) {
            throw new ResourceNotFoundException("Listing", id);
        }
        return listing.getSellerId();
    }

    /**
     * Cards for listings a member saved, keyed by listing id. A listing that is live, or that was sold (a saved ad that sold is
     * still worth showing, flagged as sold), gets a card. A listing that was taken down, rejected or never went live gets none: its
     * content was not meant to be public any more, so it is not handed out through someone's favourites either. Ids that do not
     * exist are left out as well.
     */
    public Map<UUID, ListingSummaryResponse> savedCards(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<UUID> inactiveSellers = userService.inactiveUserIds();
        List<Listing> shown = repository.findAllById(ids).stream()
                .filter(listing -> listing.getStatus().isPublic() || listing.getStatus() == ListingStatus.SOLD)
                .filter(listing -> !inactiveSellers.contains(listing.getSellerId()))
                .toList();
        return responses.summaries(shown).stream().collect(Collectors.toMap(ListingSummaryResponse::id, Function.identity()));
    }

    /**
     * How many listings each seller has: the live ones (what the public can see) and all of them, whatever their status. Every id asked
     * for is in the answer, with zeros for a seller who has none. One query for any number of sellers (an administrator's list of accounts).
     */
    public Map<UUID, SellerListingCounts> sellerCounts(Collection<UUID> sellerIds) {
        if (sellerIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, long[]> counts = new java.util.HashMap<>();
        sellerIds.forEach(id -> counts.put(id, new long[2]));
        for (ListingRepository.SellerStatusCount row : repository.countBySellerAndStatus(sellerIds)) {
            long[] seller = counts.get(row.getSellerId());
            seller[1] += row.getTotal();
            if (row.getStatus().isPublic()) {
                seller[0] += row.getTotal();
            }
        }
        return counts.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> new SellerListingCounts(e.getValue()[0], e.getValue()[1])));
    }

    /**
     * How many live listings each category and subcategory has, keyed by category id (the two kinds of id never clash: they are rows of one
     * table). A category without live listings is not in the map. Two queries however many categories there are; for the administrator's
     * category screen, which warns before a category with live listings is hidden.
     */
    public Map<Integer, Long> liveCountsByCategory() {
        Map<Integer, Long> counts = new java.util.HashMap<>();
        repository.countByCategory(ListingStatus.PUBLIC).forEach(row -> counts.merge(row.getCategoryId(), row.getTotal(), Long::sum));
        repository.countBySubcategory(ListingStatus.PUBLIC).forEach(row -> counts.merge(row.getCategoryId(), row.getTotal(), Long::sum));
        return counts;
    }

    /** The category (top-level) of each listing, keyed by listing id; unknown ids are left out. Used to see what a member likes. */
    public Map<UUID, Integer> categoryIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return repository.findAllById(ids).stream().collect(Collectors.toMap(Listing::getId, Listing::getCategoryId));
    }

    // ------------------------------------------------------------------------------------------------ internals

    private void applyStatus(Listing listing, Viewer viewer, ListingStatus target, String reason) {
        boolean owner = viewer.owns(listing);
        if (!owner && !viewer.admin()) {
            throw new ForbiddenException("You can only change your own listings.");
        }
        ListingStatus current = listing.getStatus();
        Set<ListingStatus> allowed = ListingStatusPolicy.allowedTargets(current, owner, viewer.admin(), properties.requireReview());
        if (!allowed.contains(target)) {
            throw new BusinessRuleException("A listing that is %s cannot be moved to %s.".formatted(label(current), label(target)));
        }
        if (target == ListingStatus.REJECTED && reason == null) {
            throw new FieldValidationException("reason", "Say why the listing is rejected.");
        }
        boolean publishing = current == ListingStatus.DRAFT && (target == ListingStatus.ACTIVE || target == ListingStatus.PENDING_REVIEW);
        if (publishing) {
            userService.requireActive(listing.getSellerId());
            if (imageRepository.countByListingId(listing.getId()) < 1) {
                throw new BusinessRuleException("Add at least one photo before publishing the listing.");
            }
        }
        listing.changeStatus(target, clock.instant(), reason);
        repository.saveAndFlush(listing);
        if (!owner) {
            recordModeration(listing, viewer.userId(), current, target, reason);
        }
    }

    /**
     * An administrator moved somebody else's listing: approved it, rejected it, or took it down. The seller is told, and the action is
     * written to the audit trail, in the transaction of the change. (An administrator moving their own listing is an ordinary seller.)
     */
    private void recordModeration(Listing listing, UUID administratorId, ListingStatus from, ListingStatus to, String reason) {
        AuditAction action;
        NotificationType type;
        String title;
        String body;
        switch (to) {
            case ACTIVE -> {
                action = AuditAction.LISTING_APPROVED;
                type = NotificationType.LISTING_APPROVED;
                title = "Your ad was approved";
                body = "\"%s\" is now live.".formatted(listing.getTitle());
            }
            case REJECTED -> {
                action = AuditAction.LISTING_REJECTED;
                type = NotificationType.LISTING_REJECTED;
                title = "Your ad was rejected";
                body = "\"%s\": %s".formatted(listing.getTitle(), reason);
            }
            case ARCHIVED -> {
                action = AuditAction.LISTING_TAKEN_DOWN;
                type = NotificationType.LISTING_TAKEN_DOWN;
                title = "Your ad was taken down";
                body = "\"%s\" was taken down by a moderator.".formatted(listing.getTitle());
            }
            default -> {
                return;   // the policy gives an administrator no other move on a listing that is not theirs
            }
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("title", listing.getTitle());
        details.put("from", from.name());
        details.put("to", to.name());
        if (reason != null) {
            details.put("reason", reason);
        }
        auditLog.record(administratorId, action, AuditTarget.LISTING, listing.getId(), details);
        notificationService.notify(listing.getSellerId(), type, title, body, NotificationReference.LISTING, listing.getId());
    }

    private ListingDetails validated(ListingRequest request) {
        categoryService.requireSelectable(request.categoryId(), request.subcategoryId());
        locationService.resolve(request.provinceId(), request.districtId(), request.municipalityId());
        return new ListingDetails(
                request.title(),
                request.description(),
                request.price(),
                request.priceType(),
                request.condition(),
                request.categoryId(),
                request.subcategoryId(),
                request.provinceId(),
                request.districtId(),
                request.municipalityId(),
                request.locality());
    }

    private PageResponse<ListingSummaryResponse> summaries(Page<Listing> found, Pageable page) {
        return PageResponse.from(new PageImpl<>(responses.summaries(found.getContent()), page, found.getTotalElements()));
    }

    private String frozenMessage(Listing listing, Viewer viewer, String what) {
        String message = "A listing that is %s cannot be %s.".formatted(label(listing.getStatus()), what);
        boolean canGoBackToDraft = ListingStatusPolicy
                .allowedTargets(listing.getStatus(), viewer.owns(listing), false, properties.requireReview())
                .contains(ListingStatus.DRAFT);
        return canGoBackToDraft ? message + " Move it back to draft first." : message;
    }

    static String label(ListingStatus status) {
        return status.name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }
}
