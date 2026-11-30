/**
 * <b>Administration</b> (Phase 6).
 *
 * <p>Everything only an administrator does: the start-up creation of the first administrator account, and the {@code /api/v1/admin/**}
 * screens' controllers for users, listings, categories and reports (the rules themselves live in the module that owns the data;
 * this module asks it and writes the audit trail). {@code /api/v1/admin/**} is closed to everybody else twice: by URL in
 * {@code SecurityConfig} and by {@code @PreAuthorize} on each controller.
 */
package com.resalemarket.admin;
