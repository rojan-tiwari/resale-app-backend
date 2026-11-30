package com.resalemarket.notification.entity;

/** The kind of thing a notification points at; the web app turns it into a link. Stored as text next to the id. */
public enum NotificationReference {
    LISTING,
    CONVERSATION,
    REPORT
}
