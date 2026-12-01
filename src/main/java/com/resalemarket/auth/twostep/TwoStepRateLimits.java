package com.resalemarket.auth.twostep;

import com.resalemarket.common.ratelimit.RateLimiter;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Counts, per account, the codes tried at sign-in and the password and code attempts on the setup screen. A refused attempt is a 429. */
@Component
public class TwoStepRateLimits {

    private final RateLimiter verify;
    private final RateLimiter manage;

    TwoStepRateLimits(TwoStepProperties properties, Clock clock) {
        this.verify = new RateLimiter(properties.rateLimits().verify(), clock);
        this.manage = new RateLimiter(properties.rateLimits().manage(), clock);
    }

    public void verify(UUID userId) {
        verify.check(userId.toString());
    }

    public void manage(UUID userId) {
        manage.check(userId.toString());
    }
}
