package com.resalemarket.dashboard;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Dashboard settings, bound from {@code app.dashboard.*}.
 *
 * @param adminCacheTtl how long the administrator's figures are reused. They count across large tables and are the same for every
 *                      administrator, so a screen that is refreshed in a loop must not turn into load on the database; thirty seconds is
 *                      fresh enough for "monitor basic marketplace activity". {@code 0s} switches the cache off. It is per API instance.
 */
@ConfigurationProperties(prefix = "app.dashboard")
public record DashboardProperties(@DefaultValue("30s") Duration adminCacheTtl) {

    public DashboardProperties {
        if (adminCacheTtl == null || adminCacheTtl.isNegative()) {
            throw new IllegalArgumentException("app.dashboard.admin-cache-ttl must not be negative.");
        }
    }
}
