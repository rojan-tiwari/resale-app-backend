package com.resalemarket.notification;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.resalemarket.common.exception.TooManyRequestsException;
import com.resalemarket.common.ratelimit.RateLimit;
import com.resalemarket.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NotificationRateLimitsTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-30T09:00:00Z"));

    private NotificationRateLimits limits(int poll, int write) {
        return new NotificationRateLimits(
                new NotificationProperties(new NotificationProperties.RateLimits(
                        new RateLimit(poll, Duration.ofMinutes(1)), new RateLimit(write, Duration.ofMinutes(1)))),
                clock);
    }

    @Test
    void theCallsTheHeaderRepeatsAreCountedPerMemberAndRefusedOverTheLimit() {
        NotificationRateLimits limits = limits(2, 5);
        UUID member = UUID.randomUUID();

        limits.poll(member);
        limits.poll(member);

        assertThatThrownBy(() -> limits.poll(member)).isInstanceOf(TooManyRequestsException.class);
        assertThatCode(() -> limits.poll(UUID.randomUUID())).as("another member has their own count").doesNotThrowAnyException();
    }

    @Test
    void readingAndChangingHaveSeparateCounts() {
        NotificationRateLimits limits = limits(1, 1);
        UUID member = UUID.randomUUID();

        limits.poll(member);
        assertThatCode(() -> limits.write(member)).doesNotThrowAnyException();
        assertThatThrownBy(() -> limits.write(member)).isInstanceOf(TooManyRequestsException.class);
    }

    @Test
    void theCountStartsAgainWhenTheWindowHasPassed() {
        NotificationRateLimits limits = limits(1, 1);
        UUID member = UUID.randomUUID();
        limits.poll(member);

        clock.advance(Duration.ofMinutes(2));

        assertThatCode(() -> limits.poll(member)).doesNotThrowAnyException();
    }

    @Test
    void theDefaultsAreGenerousForSeveralTabs() {
        NotificationProperties defaults = new NotificationProperties(null);

        org.assertj.core.api.Assertions.assertThat(defaults.rateLimits().poll().attempts()).isEqualTo(240);
        org.assertj.core.api.Assertions.assertThat(defaults.rateLimits().write().attempts()).isEqualTo(120);
    }
}
