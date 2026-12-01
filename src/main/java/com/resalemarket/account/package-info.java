/**
 * <b>Your data</b> (Phase 8): what a person can take with them and what they can have erased.
 *
 * <p>{@code AccountService} closes an account at its owner's request: it asks every module that keeps something about the person to remove it
 * (sessions and reset links, two-step sign-in, saved ads, notifications, the photos and descriptions of their ads, then the account itself
 * is anonymised), in one transaction. {@code AccountExportRepository} is, like the dashboards, a <b>read model</b>: it reads the tables of
 * several modules to put everything held about one person into a single file, never writes, and is covered by an integration test that fails
 * if a table or column it reads changes.
 *
 * <p>What stays after a deletion, and why, is written in the privacy notice: the messages the person sent (the other person's conversation),
 * the titles of their archived ads (the same reason), the reports they filed and the audit records of administrators.
 */
package com.resalemarket.account;
