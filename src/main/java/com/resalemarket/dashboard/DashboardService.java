package com.resalemarket.dashboard;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.resalemarket.audit.AuditLogFilter;
import com.resalemarket.audit.AuditLogService;
import com.resalemarket.category.CategoryService;
import com.resalemarket.category.dto.CategorySummary;
import com.resalemarket.dashboard.DashboardRepository.CategoryTotal;
import com.resalemarket.dashboard.dto.AdminDashboardResponse;
import com.resalemarket.dashboard.dto.MemberDashboardResponse;
import com.resalemarket.listing.ListingService;
import com.resalemarket.listing.Viewer;
import com.resalemarket.messaging.MessageService;
import com.resalemarket.messaging.dto.UnreadCountsResponse;
import com.resalemarket.notification.NotificationService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the dashboards show. The counts come from {@link DashboardRepository} (a read model); everything that another module owns and
 * knows how to answer (a member's listing cards, unread messages and notifications, category names, the audit trail) is asked of that
 * module's service.
 */
@Service
@Transactional(readOnly = true)
public class DashboardService {

    private static final int RECENT_LISTINGS = 5;
    private static final int TOP_CATEGORIES = 5;
    private static final int RECENT_ACTIVITY = 8;
    private static final int CHART_DAYS = 14;
    private static final Duration RECENT = Duration.ofDays(7);
    private static final ZoneId NEPAL = ZoneId.of(DashboardRepository.DAY_ZONE);

    private final DashboardRepository repository;
    private final ListingService listingService;
    private final MessageService messageService;
    private final NotificationService notificationService;
    private final CategoryService categoryService;
    private final AuditLogService auditLog;
    private final Clock clock;
    /** Holds the one administrator overview for a short while; {@code null} when the cache is switched off. */
    private final Cache<Boolean, AdminDashboardResponse> adminCache;

    public DashboardService(
            DashboardRepository repository,
            ListingService listingService,
            MessageService messageService,
            NotificationService notificationService,
            CategoryService categoryService,
            AuditLogService auditLog,
            DashboardProperties properties,
            Clock clock) {
        this.repository = repository;
        this.listingService = listingService;
        this.messageService = messageService;
        this.notificationService = notificationService;
        this.categoryService = categoryService;
        this.auditLog = auditLog;
        this.clock = clock;
        this.adminCache = properties.adminCacheTtl().isZero()
                ? null
                : Caffeine.newBuilder().expireAfterWrite(properties.adminCacheTtl()).maximumSize(1).build();
    }

    // ------------------------------------------------------------------------------------------------------- member

    /** The signed-in member's overview. Everything is about the member in the access token. */
    public MemberDashboardResponse member(UUID userId) {
        DashboardRepository.MemberListings listings = repository.memberListings(userId);
        UnreadCountsResponse unread = messageService.unreadCounts(userId);
        return new MemberDashboardResponse(
                counts(listings.byStatus()),
                listings.views(),
                repository.favouritesReceived(userId),
                repository.saved(userId),
                unread.unreadMessages(),
                unread.unreadConversations(),
                notificationService.unreadCount(userId).unread(),
                listingService.mine(new Viewer(userId, false), null, PageRequest.of(0, RECENT_LISTINGS)).content());
    }

    private static MemberDashboardResponse.ListingCounts counts(Map<String, Long> byStatus) {
        long total = byStatus.values().stream().mapToLong(Long::longValue).sum();
        return new MemberDashboardResponse.ListingCounts(
                byStatus.getOrDefault("DRAFT", 0L),
                byStatus.getOrDefault("PENDING_REVIEW", 0L),
                byStatus.getOrDefault("ACTIVE", 0L),
                byStatus.getOrDefault("RESERVED", 0L),
                byStatus.getOrDefault("SOLD", 0L),
                byStatus.getOrDefault("REJECTED", 0L),
                byStatus.getOrDefault("ARCHIVED", 0L),
                total);
    }

    // ------------------------------------------------------------------------------------------------- administrator

    /** The marketplace overview. The same figures are reused for {@code app.dashboard.admin-cache-ttl}. */
    public AdminDashboardResponse admin() {
        return adminCache == null ? computeAdmin() : adminCache.get(Boolean.TRUE, key -> computeAdmin());
    }

    private AdminDashboardResponse computeAdmin() {
        Instant now = clock.instant();
        Instant since = now.minus(RECENT);
        LocalDate today = LocalDate.ofInstant(now, NEPAL);
        LocalDate firstDay = today.minusDays(CHART_DAYS - 1);

        Map<String, Long> accounts = repository.accountsByStatus();
        Map<String, Long> listings = repository.listingsByStatus();
        Map<String, Long> reports = repository.reportsByStatus();

        return new AdminDashboardResponse(
                now,
                new AdminDashboardResponse.Users(
                        total(accounts),
                        accounts.getOrDefault("ACTIVE", 0L),
                        accounts.getOrDefault("SUSPENDED", 0L),
                        repository.administrators(),
                        repository.accountsCreatedSince(since)),
                new AdminDashboardResponse.Listings(
                        total(listings),
                        listings.getOrDefault("ACTIVE", 0L) + listings.getOrDefault("RESERVED", 0L),
                        listings.getOrDefault("PENDING_REVIEW", 0L),
                        listings.getOrDefault("SOLD", 0L),
                        listings.getOrDefault("REJECTED", 0L),
                        repository.listingsCreatedSince(since)),
                new AdminDashboardResponse.Reports(
                        reports.getOrDefault("OPEN", 0L), reports.getOrDefault("UNDER_REVIEW", 0L), repository.reportsHandledSince(since)),
                new AdminDashboardResponse.Messaging(repository.conversations(), repository.messagesSince(since)),
                topCategories(),
                days(DashboardRepository.Table.USERS, firstDay),
                days(DashboardRepository.Table.LISTINGS, firstDay),
                auditLog.search(new AuditLogFilter(null, null, null, null), PageRequest.of(0, RECENT_ACTIVITY)).content());
    }

    private List<AdminDashboardResponse.CategoryCount> topCategories() {
        List<CategoryTotal> top = repository.topCategories(TOP_CATEGORIES);
        Map<Integer, CategorySummary> names = categoryService.summaries(top.stream().map(CategoryTotal::categoryId).toList());
        return top.stream()
                .map(row -> new AdminDashboardResponse.CategoryCount(
                        row.categoryId(), names.containsKey(row.categoryId()) ? names.get(row.categoryId()).name() : "Unknown", row.total()))
                .toList();
    }

    private List<AdminDashboardResponse.DailyCount> days(DashboardRepository.Table table, LocalDate firstDay) {
        return repository.perDay(table, firstDay, CHART_DAYS).stream()
                .map(day -> new AdminDashboardResponse.DailyCount(day.day(), day.total()))
                .collect(Collectors.toList());
    }

    private static long total(Map<String, Long> byStatus) {
        return byStatus.values().stream().mapToLong(Long::longValue).sum();
    }
}
