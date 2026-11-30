package com.resalemarket.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.resalemarket.common.exception.TooManyRequestsException;
import com.resalemarket.common.ratelimit.RateLimit;
import com.resalemarket.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReportRateLimitsTest {

    @Test
    void aMemberMayReportOnlyAFewTimesAndOtherMembersHaveTheirOwnCount() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-30T10:00:00Z"));
        ReportRateLimits limits = new ReportRateLimits(new ReportProperties(new ReportProperties.RateLimits(new RateLimit(2, Duration.ofDays(1)))), clock);
        UUID member = UUID.randomUUID();

        limits.file(member);
        limits.file(member);

        assertThatThrownBy(() -> limits.file(member)).isInstanceOf(TooManyRequestsException.class);
        assertThatCode(() -> limits.file(UUID.randomUUID())).doesNotThrowAnyException();
        clock.advance(Duration.ofDays(1).plusSeconds(1));
        assertThatCode(() -> limits.file(member)).doesNotThrowAnyException();
    }

    @Test
    void theDefaultIsTenADay() {
        assertThat(new ReportProperties(null).rateLimits().file()).isEqualTo(new RateLimit(10, Duration.ofDays(1)));
    }
}
