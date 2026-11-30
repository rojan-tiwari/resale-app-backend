/**
 * <b>Maintenance</b> (Phase 7).
 *
 * <p>The scheduled clean-up of rows that have outlived their use: refresh tokens and password-reset links that expired, and notifications that
 * were read long ago. Each module deletes its own rows through its own service; this module only decides when and with which cut-off.
 */
package com.resalemarket.maintenance;
