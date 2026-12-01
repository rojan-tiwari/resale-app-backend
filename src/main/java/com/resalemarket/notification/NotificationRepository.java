package com.resalemarket.notification;

import com.resalemarket.notification.entity.Notification;
import com.resalemarket.notification.entity.NotificationReference;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NotificationRepository extends JpaRepository<Notification, UUID> {

    /** The member's notifications; the caller passes the order (newest first), served by {@code idx_notifications_user_created}. */
    Page<Notification> findByUserId(UUID userId, Pageable pageable);

    /** The unread ones only, served by the partial index {@code idx_notifications_user_unread}. */
    Page<Notification> findByUserIdAndReadAtIsNull(UUID userId, Pageable pageable);

    /** A notification of this member; one that belongs to somebody else is not found, so its existence is not revealed. */
    Optional<Notification> findByIdAndUserId(UUID id, UUID userId);

    long countByUserIdAndReadAtIsNull(UUID userId);

    /** Returns how many rows were deleted: 0 when there is no such notification of this member. */
    long deleteByIdAndUserId(UUID id, UUID userId);

    /** Deletes notifications that were read before {@code before}: served by {@code idx_notifications_read_at}. Unread ones are never touched. */
    /** Every notice of one person, read or not (when their account is deleted). */
    @Modifying
    @Query("delete from Notification n where n.userId = :userId")
    int deleteAllForUser(@Param("userId") UUID userId);

    @Modifying
    @Query("delete from Notification n where n.readAt is not null and n.readAt < :before")
    int deleteReadBefore(@Param("before") Instant before);

    @Modifying
    @Query("update Notification n set n.readAt = :now where n.userId = :userId and n.readAt is null")
    int markAllRead(@Param("userId") UUID userId, @Param("now") Instant now);

    @Modifying
    @Query("""
            update Notification n set n.readAt = :now
            where n.userId = :userId and n.referenceType = :referenceType and n.referenceId = :referenceId and n.readAt is null
            """)
    int markReferenceRead(
            @Param("userId") UUID userId,
            @Param("referenceType") NotificationReference referenceType,
            @Param("referenceId") UUID referenceId,
            @Param("now") Instant now);

    /**
     * Adds the "new message" notification of a conversation unless the member already has an unread one for it. The unique index
     * {@code ux_notifications_unread_message} decides, so two messages arriving at the same moment add exactly one.
     *
     * @return 1 if a notification was added, 0 if there already was an unread one
     */
    @Modifying
    @Query(nativeQuery = true, value = """
            INSERT INTO notifications (user_id, type, title, body, reference_type, reference_id, created_at)
            VALUES (:userId, 'NEW_MESSAGE', :title, :body, 'CONVERSATION', :conversationId, :now)
            ON CONFLICT (user_id, reference_id) WHERE type = 'NEW_MESSAGE' AND read_at IS NULL DO NOTHING
            """)
    int insertNewMessageIfNoneUnread(
            @Param("userId") UUID userId,
            @Param("conversationId") UUID conversationId,
            @Param("title") String title,
            @Param("body") String body,
            @Param("now") Instant now);
}
