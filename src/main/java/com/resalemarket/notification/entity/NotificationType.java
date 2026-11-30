package com.resalemarket.notification.entity;

/** What a notification is about. Stored as text; a new kind needs no migration (see {@code V6}). */
public enum NotificationType {
    /** The first unread message of a conversation (later ones add nothing until the person has opened it). */
    NEW_MESSAGE,
    /** A moderator approved a listing that was waiting for review. */
    LISTING_APPROVED,
    /** A moderator rejected a listing; the body carries the reason. */
    LISTING_REJECTED,
    /** A moderator took a listing down. */
    LISTING_TAKEN_DOWN,
    /** A report the member filed was handled and action was taken. */
    REPORT_RESOLVED,
    /** A report the member filed was reviewed and no violation was found. */
    REPORT_DISMISSED
}
