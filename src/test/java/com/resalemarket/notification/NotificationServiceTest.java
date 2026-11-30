package com.resalemarket.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.resalemarket.common.exception.ResourceNotFoundException;
import com.resalemarket.notification.dto.NotificationResponse;
import com.resalemarket.notification.entity.Notification;
import com.resalemarket.notification.entity.NotificationReference;
import com.resalemarket.notification.entity.NotificationType;
import com.resalemarket.support.MutableClock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-30T09:00:00Z");

    @Mock
    private NotificationRepository repository;

    private final MutableClock clock = new MutableClock(NOW);
    private final UUID member = UUID.randomUUID();
    private NotificationService service;

    @BeforeEach
    void setUp() {
        service = new NotificationService(repository, clock);
    }

    private Notification stored(UUID owner, Instant readAt) {
        Notification notification = Notification.of(
                owner, NotificationType.LISTING_APPROVED, "Your ad was approved", "It is live.", NotificationReference.LISTING, UUID.randomUUID(), NOW.minusSeconds(60));
        ReflectionTestUtils.setField(notification, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(notification, "readAt", readAt);
        return notification;
    }

    // --- publishing ----------------------------------------------------------------------------------------------------

    @Test
    void aNotificationIsStoredWithTheTimeOfTheClock() {
        UUID listing = UUID.randomUUID();

        service.notify(member, NotificationType.LISTING_REJECTED, "Your ad was rejected", "Photos are blurry.", NotificationReference.LISTING, listing);

        ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getUserId()).isEqualTo(member);
        assertThat(saved.getValue().getType()).isEqualTo(NotificationType.LISTING_REJECTED);
        assertThat(saved.getValue().getTitle()).isEqualTo("Your ad was rejected");
        assertThat(saved.getValue().getBody()).isEqualTo("Photos are blurry.");
        assertThat(saved.getValue().getReferenceType()).isEqualTo(NotificationReference.LISTING);
        assertThat(saved.getValue().getReferenceId()).isEqualTo(listing);
        assertThat(saved.getValue().getCreatedAt()).isEqualTo(NOW);
        assertThat(saved.getValue().isRead()).isFalse();
    }

    @Test
    void aModeratorsLongNoteIsShortenedNotRefused() {
        String longNote = "x".repeat(900);

        service.notify(member, NotificationType.LISTING_REJECTED, "t".repeat(400), longNote, null, null);

        ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getTitle()).hasSize(NotificationService.TITLE_MAX).endsWith("…");
        assertThat(saved.getValue().getBody()).hasSize(NotificationService.BODY_MAX).endsWith("…");
    }

    @Test
    void shorteningNeverCutsACharacterInHalf() {
        String nepali = "नमस्ते".repeat(200);   // combining marks and surrogate-free, but several UTF-16 units per visible letter

        String shortened = NotificationService.shorten(nepali, 50);

        assertThat(shortened.codePointCount(0, shortened.length())).isEqualTo(50);
        assertThat(NotificationService.shorten("😀".repeat(80), 10)).isEqualTo("😀".repeat(9) + "…");
        assertThat(NotificationService.shorten("short", 10)).isEqualTo("short");
        assertThat(NotificationService.shorten(null, 10)).isNull();
    }

    @Test
    void aNewMessageNoticeCarriesTheSendersNameAndGoesThroughTheDeduplicatingInsert() {
        UUID conversation = UUID.randomUUID();

        service.notifyNewMessage(member, conversation, "Sita");

        verify(repository).insertNewMessageIfNoneUnread(member, conversation, "New message from Sita", "Open the conversation to read and reply.", NOW);
        verify(repository, never()).save(any());
    }

    @Test
    void openingAThingMarksItsNoticesRead() {
        UUID conversation = UUID.randomUUID();
        when(repository.markReferenceRead(member, NotificationReference.CONVERSATION, conversation, NOW)).thenReturn(1);

        assertThat(service.markReferenceRead(member, NotificationReference.CONVERSATION, conversation)).isEqualTo(1);
    }

    // --- the member's list ---------------------------------------------------------------------------------------------

    @Test
    void theListIsNewestFirstWhateverTheCallerAsksFor() {
        Pageable asked = PageRequest.of(2, 15, org.springframework.data.domain.Sort.by("title"));
        when(repository.findByUserId(any(), any())).thenReturn(new PageImpl<>(List.of(stored(member, null)), PageRequest.of(2, 15), 31));

        var page = service.list(member, false, asked);

        ArgumentCaptor<Pageable> used = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).findByUserId(org.mockito.ArgumentMatchers.eq(member), used.capture());
        assertThat(used.getValue().getPageNumber()).isEqualTo(2);
        assertThat(used.getValue().getPageSize()).isEqualTo(15);
        assertThat(used.getValue().getSort().toString()).isEqualTo("createdAt: DESC,id: ASC");
        assertThat(page.totalElements()).isEqualTo(31);
        assertThat(page.content()).hasSize(1);
        assertThat(page.content().getFirst().read()).isFalse();
    }

    @Test
    void theUnreadFilterUsesTheUnreadQuery() {
        when(repository.findByUserIdAndReadAtIsNull(any(), any())).thenReturn(Page.empty());

        service.list(member, true, PageRequest.of(0, 20));

        verify(repository).findByUserIdAndReadAtIsNull(org.mockito.ArgumentMatchers.eq(member), any());
        verify(repository, never()).findByUserId(any(), any());
    }

    @Test
    void theBellShowsTheUnreadCount() {
        when(repository.countByUserIdAndReadAtIsNull(member)).thenReturn(7L);

        assertThat(service.unreadCount(member).unread()).isEqualTo(7);
    }

    // --- marking and deleting ------------------------------------------------------------------------------------------

    @Test
    void markingReadSetsTheTimeOnce() {
        Notification unread = stored(member, null);
        when(repository.findByIdAndUserId(unread.getId(), member)).thenReturn(Optional.of(unread));

        NotificationResponse first = service.markRead(member, unread.getId());
        clock.advance(java.time.Duration.ofMinutes(5));
        NotificationResponse again = service.markRead(member, unread.getId());

        assertThat(first.read()).isTrue();
        assertThat(first.readAt()).isEqualTo(NOW);
        assertThat(again.readAt()).as("the first time is kept").isEqualTo(NOW);
    }

    @Test
    void aNotificationOfSomebodyElseDoesNotExist() {
        UUID id = UUID.randomUUID();
        when(repository.findByIdAndUserId(id, member)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.markRead(member, id)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void markingAllReadAnswersWithWhatIsLeft() {
        when(repository.countByUserIdAndReadAtIsNull(member)).thenReturn(0L);

        assertThat(service.markAllRead(member).unread()).isZero();

        verify(repository).markAllRead(member, NOW);
    }

    @Test
    void deletingOneThatIsNotTheMembersIsNotFound() {
        UUID id = UUID.randomUUID();
        when(repository.deleteByIdAndUserId(id, member)).thenReturn(0L);

        assertThatThrownBy(() -> service.delete(member, id)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void deletingTheMembersOwnSucceeds() {
        UUID id = UUID.randomUUID();
        when(repository.deleteByIdAndUserId(id, member)).thenReturn(1L);

        service.delete(member, id);

        verify(repository).deleteByIdAndUserId(id, member);
    }
}
