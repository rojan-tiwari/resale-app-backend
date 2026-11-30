package com.resalemarket.notification;

import com.resalemarket.common.ratelimit.RateLimiter;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Per-member limits on notification calls; a refused call becomes a 429 with {@code Retry-After}, answered before any work is done. */
@Component
class NotificationRateLimits {

    private final RateLimiter poll;
    private final RateLimiter write;

    NotificationRateLimits(NotificationProperties properties, Clock clock) {
        this.poll = new RateLimiter(properties.rateLimits().poll(), clock);
        this.write = new RateLimiter(properties.rateLimits().write(), clock);
    }

    void poll(UUID userId) {
        poll.check(userId.toString());
    }

    void write(UUID userId) {
        write.check(userId.toString());
    }
}
