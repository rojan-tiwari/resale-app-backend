package com.resalemarket.notification.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * One entry of a member's notification list. The member and the thing it points at are plain ids of other modules; the database
 * insists that a reference has both its kind and its id or neither ({@code chk_notifications_reference}). Only {@code read_at}
 * ever changes.
 */
@Entity
@Table(name = "notifications")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 40)
    private NotificationType type;

    @Column(nullable = false, updatable = false, length = 150)
    private String title;

    @Column(updatable = false, length = 500)
    private String body;

    @Enumerated(EnumType.STRING)
    @Column(name = "reference_type", updatable = false, length = 30)
    private NotificationReference referenceType;

    @Column(name = "reference_id", updatable = false)
    private UUID referenceId;

    @Column(name = "read_at")
    private Instant readAt;

    /** Set by the application from its {@code Clock}, like a message's date, so ordering and tests agree on the time. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public static Notification of(
            UUID userId,
            NotificationType type,
            String title,
            String body,
            NotificationReference referenceType,
            UUID referenceId,
            Instant createdAt) {
        Notification notification = new Notification();
        notification.userId = userId;
        notification.type = type;
        notification.title = title;
        notification.body = body;
        notification.referenceType = referenceType;
        notification.referenceId = referenceId;
        notification.createdAt = createdAt;
        return notification;
    }

    public boolean isRead() {
        return readAt != null;
    }

    /** Marks it read. Doing it again keeps the first time. */
    public void markRead(Instant now) {
        if (readAt == null) {
            readAt = now;
        }
    }
}
