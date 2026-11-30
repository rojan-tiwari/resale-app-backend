/**
 * <b>Dashboards</b> (Phase 6).
 *
 * <p>What a member sees about their own activity (their listings by status, views, who saved their ads, what they have not read) and what
 * an administrator sees about the marketplace (accounts, listings, reports, messages, the last two weeks day by day, the most recent
 * administrative actions).
 *
 * <p>A dashboard is a <b>read model</b>: it only reads, and it counts across tables of several modules in a few grouped statements instead
 * of asking each module one number at a time. That is the one place where a module reads tables it does not own; it is limited to
 * {@code DashboardRepository}, never writes, and is covered by integration tests that fail if a table or column it reads changes.
 * Everything else (listing cards, unread messages and notifications, category names, the audit trail) is asked of the owning module's
 * service.
 */
package com.resalemarket.dashboard;
