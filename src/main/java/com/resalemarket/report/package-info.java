/**
 * <b>Reports and moderation</b> (Phase 6).
 *
 * <p>Members report listings that look like scams, prohibited items, duplicates or spam; administrators work the queue: start a review,
 * resolve (optionally taking the listing down) or dismiss. Owns {@code listing_reports}. Listings are reached only through
 * {@code ListingService}, people through {@code UserService}; reporters are told the outcome through {@code NotificationService} and
 * every administrator decision is written to the audit trail in the same transaction.
 */
package com.resalemarket.report;
