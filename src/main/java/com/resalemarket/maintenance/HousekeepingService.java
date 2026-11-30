package com.resalemarket.maintenance;

import com.resalemarket.auth.PasswordResetTokens;
import com.resalemarket.auth.RefreshTokenService;
import com.resalemarket.notification.NotificationService;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Deletes what has outlived its use. Each module removes its own rows in its own transaction, so a failure in one does not undo the others, and
 * running it twice (two API instances, or by hand) does no harm: a delete of rows that are already gone changes nothing.
 */
@Service
public class HousekeepingService {

    private static final Logger log = LoggerFactory.getLogger(HousekeepingService.class);

    private final RefreshTokenService refreshTokens;
    private final PasswordResetTokens passwordResetTokens;
    private final NotificationService notifications;
    private final HousekeepingProperties properties;
    private final Clock clock;

    public HousekeepingService(
            RefreshTokenService refreshTokens,
            PasswordResetTokens passwordResetTokens,
            NotificationService notifications,
            HousekeepingProperties properties,
            Clock clock) {
        this.refreshTokens = refreshTokens;
        this.passwordResetTokens = passwordResetTokens;
        this.notifications = notifications;
        this.properties = properties;
        this.clock = clock;
    }

    /** How many rows each step removed. */
    public record Result(int refreshTokens, int passwordResetTokens, int notifications) {
    }

    public Result run() {
        Instant now = clock.instant();
        Instant tokenCutoff = now.minus(properties.expiredTokenGrace());
        int sessions = refreshTokens.deleteExpiredBefore(tokenCutoff);
        int links = passwordResetTokens.deleteExpiredBefore(tokenCutoff);
        int notices = notifications.deleteReadBefore(now.minus(properties.readNotificationRetention()));
        log.info("Housekeeping removed {} expired refresh tokens, {} expired password-reset links and {} old read notifications", sessions, links, notices);
        return new Result(sessions, links, notices);
    }
}
