package com.resalemarket.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.resalemarket.auth.PasswordResetTokens;
import com.resalemarket.auth.RefreshTokenService;
import com.resalemarket.notification.NotificationService;
import com.resalemarket.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class HousekeepingServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");

    @Mock
    private RefreshTokenService refreshTokens;

    @Mock
    private PasswordResetTokens passwordResetTokens;

    @Mock
    private NotificationService notifications;

    private final HousekeepingProperties properties = new HousekeepingProperties(true, "0 30 3 * * *", Duration.ofDays(7), Duration.ofDays(90));

    @Test
    void everyStepGetsItsOwnCutOffMeasuredFromNow() {
        when(refreshTokens.deleteExpiredBefore(NOW.minus(Duration.ofDays(7)))).thenReturn(5);
        when(passwordResetTokens.deleteExpiredBefore(NOW.minus(Duration.ofDays(7)))).thenReturn(2);
        when(notifications.deleteReadBefore(NOW.minus(Duration.ofDays(90)))).thenReturn(11);

        HousekeepingService.Result result = new HousekeepingService(refreshTokens, passwordResetTokens, notifications, properties, new MutableClock(NOW)).run();

        assertThat(result).isEqualTo(new HousekeepingService.Result(5, 2, 11));
        verify(refreshTokens).deleteExpiredBefore(NOW.minus(Duration.ofDays(7)));
        verify(passwordResetTokens).deleteExpiredBefore(NOW.minus(Duration.ofDays(7)));
        verify(notifications).deleteReadBefore(NOW.minus(Duration.ofDays(90)));
    }

    @Test
    void theJobNeverLetsAFailureEscapeToTheScheduler() {
        HousekeepingService failing = org.mockito.Mockito.mock(HousekeepingService.class);
        when(failing.run()).thenThrow(new IllegalStateException("database is down"));

        new HousekeepingJob(failing).nightly();   // does not throw

        verify(failing).run();
    }
}
