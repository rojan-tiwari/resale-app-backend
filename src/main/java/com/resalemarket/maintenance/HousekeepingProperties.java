package com.resalemarket.maintenance;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Housekeeping settings, bound from {@code app.housekeeping.*}.
 *
 * @param enabled                   whether the job runs by itself (every API instance runs it; the deletes are idempotent, so that is harmless)
 * @param cron                      when, as a Spring cron expression in the {@code Asia/Kathmandu} zone: by default every night at 03:30
 * @param expiredTokenGrace         how long after it expired a token is kept (a refresh token's expiry is only "too late to use"; the grace keeps recent
 *                                  history for investigating a reported theft)
 * @param readNotificationRetention how long a notification is kept after the member read it
 */
@ConfigurationProperties(prefix = "app.housekeeping")
public record HousekeepingProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("0 30 3 * * *") String cron,
        @DefaultValue("7d") Duration expiredTokenGrace,
        @DefaultValue("90d") Duration readNotificationRetention) {

    public HousekeepingProperties {
        if (cron == null || cron.isBlank()) {
            throw new IllegalArgumentException("app.housekeeping.cron must not be empty.");
        }
        if (expiredTokenGrace == null || expiredTokenGrace.isNegative()) {
            throw new IllegalArgumentException("app.housekeeping.expired-token-grace must not be negative.");
        }
        if (readNotificationRetention == null || readNotificationRetention.isNegative()) {
            throw new IllegalArgumentException("app.housekeeping.read-notification-retention must not be negative.");
        }
    }
}
