package com.resalemarket.common.config;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * A single injectable {@link Clock} (always UTC) so time-dependent code, such as token expiry, can be tested
 * deterministically. All timestamps are stored in UTC and converted to Nepal time only in the UI.
 *
 * <p>The clock reads <b>whole microseconds</b>, the precision of PostgreSQL's {@code timestamptz}. A JVM on Linux reads the system clock to the
 * nanosecond (one on macOS to the microsecond), and a time that is stored, then read back, would otherwise differ from the one the same request
 * had just answered with: {@code 16:49:31.668990584Z} at first, {@code 16:49:31.668991Z} ever after.
 * (It is not {@code Clock.tick(clock, Duration.ofNanos(1000))}: on Java 21 that clock's {@code millis()} divides by zero for any tick shorter
 * than a millisecond, which broke registration.)
 */
@Configuration
public class ClockConfig {

    @Bean
    Clock clock() {
        return new MicrosecondClock(Clock.systemUTC());
    }

    /** Delegates to a base clock and cuts every instant to whole microseconds. */
    static final class MicrosecondClock extends Clock {

        private final Clock base;

        MicrosecondClock(Clock base) {
            this.base = base;
        }

        @Override
        public ZoneId getZone() {
            return base.getZone();
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MicrosecondClock(base.withZone(zone));
        }

        @Override
        public Instant instant() {
            return base.instant().truncatedTo(ChronoUnit.MICROS);
        }
    }
}
