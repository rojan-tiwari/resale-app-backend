package com.resalemarket.notification;

import com.resalemarket.common.exception.ResourceNotFoundException;
import com.resalemarket.common.response.PageResponse;
import com.resalemarket.notification.dto.NotificationCountResponse;
import com.resalemarket.notification.dto.NotificationResponse;
import com.resalemarket.notification.entity.Notification;
import com.resalemarket.notification.entity.NotificationReference;
import com.resalemarket.notification.entity.NotificationType;
import java.time.Clock;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A member's notifications. Other modules <b>publish</b> through {@link #notify} and {@link #notifyNewMessage}, which join the
 * caller's transaction: a notification exists exactly when the thing it announces was committed. The member reads, marks and deletes
 * their own; a notification of somebody else does not exist (404), so ids cannot be probed.
 */
@Service
@Transactional(readOnly = true)
public class NotificationService {

    /** Newest first; the id breaks ties so paging never repeats or skips one. */
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"));

    static final int TITLE_MAX = 150;
    static final int BODY_MAX = 500;

    private final NotificationRepository repository;
    private final Clock clock;

    public NotificationService(NotificationRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    // -------------------------------------------------------------------------------------------- publishing (other modules)

    /** Adds a notification for a member. Text longer than the columns hold is shortened, never refused: a moderator's note must not fail an approval. */
    @Transactional
    public void notify(
            UUID userId, NotificationType type, String title, String body, NotificationReference referenceType, UUID referenceId) {
        repository.save(Notification.of(
                userId, type, shorten(title, TITLE_MAX), shorten(body, BODY_MAX), referenceType, referenceId, clock.instant()));
    }

    /**
     * Tells a member that somebody wrote to them in a conversation, unless they already have an unread notice for it: a chat of many
     * messages makes one notification until the member has opened it.
     */
    @Transactional
    public void notifyNewMessage(UUID recipientId, UUID conversationId, String senderName) {
        String title = shorten("New message from " + senderName, TITLE_MAX);
        repository.insertNewMessageIfNoneUnread(recipientId, conversationId, title, "Open the conversation to read and reply.", clock.instant());
    }

    /** Marks what the member has about this thing as read, which is what opening it means (the conversation's notice when its chat opens). */
    @Transactional
    public int markReferenceRead(UUID userId, NotificationReference referenceType, UUID referenceId) {
        return repository.markReferenceRead(userId, referenceType, referenceId, clock.instant());
    }

    // ------------------------------------------------------------------------------------------- the member's own list

    /** The member's notifications, newest first; only {@code page} and {@code size} of the pageable are used. */
    public PageResponse<NotificationResponse> list(UUID userId, boolean unreadOnly, Pageable pageable) {
        Pageable page = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), NEWEST_FIRST);
        Page<Notification> found = unreadOnly ? repository.findByUserIdAndReadAtIsNull(userId, page) : repository.findByUserId(userId, page);
        return PageResponse.from(found, NotificationService::toResponse);
    }

    /** The number on the bell: one query over the partial index of unread rows. */
    public NotificationCountResponse unreadCount(UUID userId) {
        return new NotificationCountResponse(repository.countByUserIdAndReadAtIsNull(userId));
    }

    /**
     * Marks one notification read. Doing it again is harmless and keeps the first time.
     *
     * @throws ResourceNotFoundException if there is no such notification of this member
     */
    @Transactional
    public NotificationResponse markRead(UUID userId, UUID id) {
        Notification notification = repository.findByIdAndUserId(id, userId).orElseThrow(() -> new ResourceNotFoundException("Notification", id));
        notification.markRead(clock.instant());
        return toResponse(notification);
    }

    /** Marks all of the member's notifications read and says what is left (nothing, unless one arrived in the meantime). */
    @Transactional
    public NotificationCountResponse markAllRead(UUID userId) {
        repository.markAllRead(userId, clock.instant());
        return unreadCount(userId);
    }

    /**
     * Removes one notification of the member.
     *
     * @throws ResourceNotFoundException if there is no such notification of this member
     */
    @Transactional
    public void delete(UUID userId, UUID id) {
        if (repository.deleteByIdAndUserId(id, userId) == 0) {
            throw new ResourceNotFoundException("Notification", id);
        }
    }

    /** Removes every notice of a person (when their account is deleted). */
    @Transactional
    public int deleteAll(UUID userId) {
        return repository.deleteAllForUser(userId);
    }

    /** Housekeeping: deletes notifications that were read before {@code before}. What the member has not read stays until they do. */
    @Transactional
    public int deleteReadBefore(java.time.Instant before) {
        return repository.deleteReadBefore(before);
    }

    // ------------------------------------------------------------------------------------------------------ internals

    private static NotificationResponse toResponse(Notification notification) {
        return new NotificationResponse(
                notification.getId(),
                notification.getType(),
                notification.getTitle(),
                notification.getBody(),
                notification.getReferenceType(),
                notification.getReferenceId(),
                notification.isRead(),
                notification.getReadAt(),
                notification.getCreatedAt());
    }

    /** Cuts text to what the column holds, on a code point boundary; {@code null} stays {@code null}. */
    static String shorten(String text, int max) {
        if (text == null || text.codePointCount(0, text.length()) <= max) {
            return text;
        }
        int end = text.offsetByCodePoints(0, max - 1);
        return text.substring(0, end) + "…";
    }
}
