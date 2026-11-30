package com.resalemarket.report;

import com.resalemarket.common.ratelimit.RateLimiter;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Per-member limit on reporting; a refused call becomes a 429 with {@code Retry-After}, answered before any work is done. */
@Component
class ReportRateLimits {

    private final RateLimiter file;

    ReportRateLimits(ReportProperties properties, Clock clock) {
        this.file = new RateLimiter(properties.rateLimits().file(), clock);
    }

    void file(UUID userId) {
        file.check(userId.toString());
    }
}
