package com.resalemarket.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class HousekeepingPropertiesTest {

    @Test
    void theDefaultsRunEveryNightKeepAWeekOfExpiredTokensAndThreeMonthsOfReadNotices() {
        HousekeepingProperties properties = new HousekeepingProperties(true, "0 30 3 * * *", Duration.ofDays(7), Duration.ofDays(90));

        assertThat(properties.enabled()).isTrue();
        assertThat(properties.expiredTokenGrace()).isEqualTo(Duration.ofDays(7));
        assertThat(properties.readNotificationRetention()).isEqualTo(Duration.ofDays(90));
    }

    @Test
    void anEmptyScheduleOrANegativeAgeStopsTheStartUp() {
        assertThatThrownBy(() -> new HousekeepingProperties(true, " ", Duration.ZERO, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HousekeepingProperties(true, null, Duration.ZERO, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HousekeepingProperties(true, "0 0 * * * *", Duration.ofDays(-1), Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HousekeepingProperties(true, "0 0 * * * *", Duration.ZERO, Duration.ofSeconds(-1))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void zeroIsAllowedAndMeansNoGraceAtAll() {
        assertThat(new HousekeepingProperties(false, "0 0 * * * *", Duration.ZERO, Duration.ZERO).expiredTokenGrace()).isZero();
    }
}
