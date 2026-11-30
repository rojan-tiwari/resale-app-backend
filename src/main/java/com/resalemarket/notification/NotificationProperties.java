package com.resalemarket.notification;

import com.resalemarket.common.ratelimit.RateLimit;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Notification settings, bound from {@code app.notification.*}.
 *
 * @param rateLimits how often one member may ask for, or change, their notifications
 */
@ConfigurationProperties(prefix = "app.notification")
public record NotificationProperties(@DefaultValue RateLimits rateLimits) {

    public NotificationProperties {
        rateLimits = rateLimits != null ? rateLimits : new RateLimits(null, null);   // @DefaultValue only applies when binding from configuration
    }

    /**
     * Both are counted per signed-in member.
     *
     * @param poll  the calls the header repeats (the unread count every 30 seconds) and the list; several tabs fit, a script does not
     * @param write marking as read and deleting
     */
    public record RateLimits(RateLimit poll, RateLimit write) {

        public RateLimits {
            poll = poll != null ? poll : new RateLimit(240, Duration.ofMinutes(1));
            write = write != null ? write : new RateLimit(120, Duration.ofMinutes(1));
        }
    }
}
