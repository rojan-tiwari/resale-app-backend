/**
 * <b>Notifications</b> (Phase 6).
 *
 * <p>The in-app notifications of a member: a new message, a listing approved, rejected or taken down by a moderator, the outcome of
 * a report they filed. Owns {@code notifications} and depends on no other module, so any module may publish through
 * {@link com.resalemarket.notification.NotificationService} without creating a cycle. Only the member a notification belongs to can
 * read, mark or delete it; for anybody else it does not exist (404).
 */
package com.resalemarket.notification;
