package com.resalemarket.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class ClockConfigTest {

    private final Clock clock = new ClockConfig().clock();

    @Test
    void everyInstantIsWholeMicrosecondsSoItSurvivesTheDatabaseUnchanged() {
        for (int i = 0; i < 2_000; i++) {
            Instant now = clock.instant();
            assertThat(now.getNano() % 1_000).as("nanoseconds beyond the microsecond in %s", now).isZero();
        }
    }

    @Test
    void millisecondsWorkToo() {
        // Clock.tick(..., a tick under one millisecond) divides by zero here on Java 21; this clock must not.
        assertThat(clock.millis()).isPositive();
        assertThat(clock.withZone(ZoneOffset.ofHours(5)).instant().getNano() % 1_000).isZero();
    }

    @Test
    void itIsStillTheSystemTimeInUtc() {
        assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
        assertThat(Math.abs(clock.millis() - System.currentTimeMillis())).isLessThan(1_000);
    }
}
