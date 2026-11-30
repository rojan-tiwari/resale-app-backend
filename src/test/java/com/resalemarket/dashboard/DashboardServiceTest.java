package com.resalemarket.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.resalemarket.audit.AuditLogFilter;
import com.resalemarket.audit.AuditLogService;
import com.resalemarket.category.CategoryService;
import com.resalemarket.category.dto.CategorySummary;
import com.resalemarket.common.response.PageResponse;
import com.resalemarket.dashboard.dto.AdminDashboardResponse;
import com.resalemarket.dashboard.dto.MemberDashboardResponse;
import com.resalemarket.listing.ListingService;
import com.resalemarket.listing.Viewer;
import com.resalemarket.listing.dto.ListingSummaryResponse;
import com.resalemarket.messaging.MessageService;
import com.resalemarket.messaging.dto.UnreadCountsResponse;
import com.resalemarket.notification.NotificationService;
import com.resalemarket.notification.dto.NotificationCountResponse;
import com.resalemarket.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

@ExtendWith(MockitoExtension.class)
class DashboardServiceTest {

    /** 18:00 UTC on 30 November is 23:45 in Nepal: still the 30th there; an hour later it is already the 1st of December. */
    private static final Instant NOW = Instant.parse("2026-11-30T18:00:00Z");

    @Mock
    private DashboardRepository repository;

    @Mock
    private ListingService listingService;

    @Mock
    private MessageService messageService;

    @Mock
    private NotificationService notificationService;

    @Mock
    private CategoryService categoryService;

    @Mock
    private AuditLogService auditLog;

    private final MutableClock clock = new MutableClock(NOW);
    private final UUID member = UUID.randomUUID();
    private DashboardService service;

    @BeforeEach
    void setUp() {
        service = serviceWithCache(Duration.ZERO);
    }

    private DashboardService serviceWithCache(Duration ttl) {
        return new DashboardService(repository, listingService, messageService, notificationService, categoryService, auditLog, new DashboardProperties(ttl), clock);
    }

    // --- the member ----------------------------------------------------------------------------------------------------

    @Test
    void theMembersOverviewGathersTheirNumbersAndTheirNewestListings() {
        ListingSummaryResponse card = org.mockito.Mockito.mock(ListingSummaryResponse.class);
        when(repository.memberListings(member)).thenReturn(new DashboardRepository.MemberListings(
                Map.of("DRAFT", 1L, "ACTIVE", 3L, "RESERVED", 1L, "SOLD", 2L, "REJECTED", 1L, "ARCHIVED", 4L), 250));
        when(repository.favouritesReceived(member)).thenReturn(9L);
        when(repository.saved(member)).thenReturn(6L);
        when(messageService.unreadCounts(member)).thenReturn(new UnreadCountsResponse(5, 2));
        when(notificationService.unreadCount(member)).thenReturn(new NotificationCountResponse(3));
        when(listingService.mine(any(Viewer.class), org.mockito.ArgumentMatchers.isNull(), any(Pageable.class)))
                .thenReturn(new PageResponse<>(List.of(card), 0, 5, 1, 1, true, true));

        MemberDashboardResponse overview = service.member(member);

        assertThat(overview.listings()).isEqualTo(new MemberDashboardResponse.ListingCounts(1, 0, 3, 1, 2, 1, 4, 12));
        assertThat(overview.totalViews()).isEqualTo(250);
        assertThat(overview.favouritesReceived()).isEqualTo(9);
        assertThat(overview.savedByMe()).isEqualTo(6);
        assertThat(overview.unreadMessages()).isEqualTo(5);
        assertThat(overview.unreadConversations()).isEqualTo(2);
        assertThat(overview.unreadNotifications()).isEqualTo(3);
        assertThat(overview.recentListings()).containsExactly(card);
        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        ArgumentCaptor<Viewer> viewer = ArgumentCaptor.forClass(Viewer.class);
        verify(listingService).mine(viewer.capture(), org.mockito.ArgumentMatchers.isNull(), page.capture());
        assertThat(viewer.getValue().userId()).isEqualTo(member);
        assertThat(viewer.getValue().admin()).as("the member sees their own list as a member, whatever their roles").isFalse();
        assertThat(page.getValue().getPageSize()).isEqualTo(5);
    }

    @Test
    void aMemberWithNothingGetsZerosAndAnEmptyList() {
        when(repository.memberListings(member)).thenReturn(new DashboardRepository.MemberListings(Map.of(), 0));
        when(messageService.unreadCounts(member)).thenReturn(new UnreadCountsResponse(0, 0));
        when(notificationService.unreadCount(member)).thenReturn(new NotificationCountResponse(0));
        when(listingService.mine(any(Viewer.class), org.mockito.ArgumentMatchers.isNull(), any(Pageable.class)))
                .thenReturn(new PageResponse<>(List.of(), 0, 5, 0, 0, true, true));

        MemberDashboardResponse overview = service.member(member);

        assertThat(overview.listings()).isEqualTo(new MemberDashboardResponse.ListingCounts(0, 0, 0, 0, 0, 0, 0, 0));
        assertThat(overview.recentListings()).isEmpty();
    }

    // --- the administrator ---------------------------------------------------------------------------------------------

    private void marketplaceHasSomething() {
        when(repository.accountsByStatus()).thenReturn(Map.of("ACTIVE", 90L, "SUSPENDED", 4L, "DELETED", 1L));
        when(repository.administrators()).thenReturn(2L);
        when(repository.accountsCreatedSince(NOW.minus(Duration.ofDays(7)))).thenReturn(12L);
        when(repository.listingsByStatus()).thenReturn(Map.of("ACTIVE", 40L, "RESERVED", 5L, "PENDING_REVIEW", 3L, "SOLD", 20L, "REJECTED", 2L, "DRAFT", 10L));
        when(repository.listingsCreatedSince(NOW.minus(Duration.ofDays(7)))).thenReturn(30L);
        when(repository.reportsByStatus()).thenReturn(Map.of("OPEN", 6L, "UNDER_REVIEW", 2L, "RESOLVED", 9L, "DISMISSED", 4L));
        when(repository.reportsHandledSince(NOW.minus(Duration.ofDays(7)))).thenReturn(5L);
        when(repository.conversations()).thenReturn(70L);
        when(repository.messagesSince(NOW.minus(Duration.ofDays(7)))).thenReturn(400L);
        when(repository.topCategories(5)).thenReturn(List.of(new DashboardRepository.CategoryTotal(3, 25), new DashboardRepository.CategoryTotal(99, 4)));
        when(categoryService.summaries(List.of(3, 99))).thenReturn(Map.of(3, new CategorySummary(3, "Electronics", "electronics")));
        when(repository.perDay(any(), any(), org.mockito.ArgumentMatchers.eq(14))).thenReturn(List.of(new DashboardRepository.DayTotal(LocalDate.of(2026, 11, 30), 2)));
        when(auditLog.search(any(AuditLogFilter.class), any(Pageable.class))).thenReturn(new PageResponse<>(List.of(), 0, 8, 0, 0, true, true));
    }

    @Test
    void theAdministratorsOverviewAddsUpTheStatusesAndNamesTheCategories() {
        marketplaceHasSomething();

        AdminDashboardResponse overview = service.admin();

        assertThat(overview.generatedAt()).isEqualTo(NOW);
        assertThat(overview.users()).isEqualTo(new AdminDashboardResponse.Users(95, 90, 4, 2, 12));
        assertThat(overview.listings()).isEqualTo(new AdminDashboardResponse.Listings(80, 45, 3, 20, 2, 30));
        assertThat(overview.reports()).isEqualTo(new AdminDashboardResponse.Reports(6, 2, 5));
        assertThat(overview.messaging()).isEqualTo(new AdminDashboardResponse.Messaging(70, 400));
        assertThat(overview.topCategories()).containsExactly(
                new AdminDashboardResponse.CategoryCount(3, "Electronics", 25), new AdminDashboardResponse.CategoryCount(99, "Unknown", 4));
        assertThat(overview.signupsByDay()).containsExactly(new AdminDashboardResponse.DailyCount(LocalDate.of(2026, 11, 30), 2));
    }

    @Test
    void theChartStartsThirteenNepalDaysBeforeTodayAndTodayIsTheNepalDayNotTheUtcOne() {
        marketplaceHasSomething();
        service.admin();
        ArgumentCaptor<LocalDate> first = ArgumentCaptor.forClass(LocalDate.class);
        verify(repository, times(2)).perDay(any(), first.capture(), org.mockito.ArgumentMatchers.eq(14));
        assertThat(first.getAllValues()).containsOnly(LocalDate.of(2026, 11, 17));   // 17 Nov .. 30 Nov is 14 days

        // an hour later it is already the next day in Nepal, though still the same day in UTC
        clock.advance(Duration.ofHours(1));
        org.mockito.Mockito.clearInvocations(repository);
        when(repository.perDay(any(), any(), org.mockito.ArgumentMatchers.eq(14))).thenReturn(List.of());
        when(repository.accountsByStatus()).thenReturn(Map.of());
        when(repository.listingsByStatus()).thenReturn(Map.of());
        when(repository.reportsByStatus()).thenReturn(Map.of());
        when(repository.topCategories(5)).thenReturn(List.of());
        when(categoryService.summaries(List.of())).thenReturn(Map.of());

        service.admin();

        verify(repository, times(2)).perDay(any(), first.capture(), org.mockito.ArgumentMatchers.eq(14));
        assertThat(first.getValue()).isEqualTo(LocalDate.of(2026, 11, 18));   // 18 Nov .. 1 Dec
    }

    @Test
    void theOverviewIsReusedWhileItIsFreshAndCountedAgainAfterwards() {
        DashboardService cached = serviceWithCache(Duration.ofSeconds(30));
        marketplaceHasSomething();

        AdminDashboardResponse first = cached.admin();
        AdminDashboardResponse second = cached.admin();

        assertThat(second).isSameAs(first);
        verify(repository, times(1)).accountsByStatus();
    }

    @Test
    void withTheCacheSwitchedOffEveryCallCounts() {
        marketplaceHasSomething();

        service.admin();
        service.admin();

        verify(repository, times(2)).accountsByStatus();
    }

    @Test
    void aNegativeCacheTimeIsRefusedAtStartUp() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new DashboardProperties(Duration.ofSeconds(-1))).isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new DashboardProperties(null)).isInstanceOf(IllegalArgumentException.class);
    }
}
