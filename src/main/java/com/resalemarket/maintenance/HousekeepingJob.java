package com.resalemarket.maintenance;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs {@link HousekeepingService} on a schedule. A failure is logged and the next night tries again: a scheduled task that throws must never
 * stop the scheduler or take anything else down. Switched off with {@code app.housekeeping.enabled=false} (the tests do, and call the service directly).
 */
@Component
@EnableScheduling
@ConditionalOnProperty(prefix = "app.housekeeping", name = "enabled", havingValue = "true", matchIfMissing = true)
class HousekeepingJob {

    private static final Logger log = LoggerFactory.getLogger(HousekeepingJob.class);

    private final HousekeepingService housekeeping;

    HousekeepingJob(HousekeepingService housekeeping) {
        this.housekeeping = housekeeping;
    }

    @Scheduled(cron = "${app.housekeeping.cron:0 30 3 * * *}", zone = "Asia/Kathmandu")
    void nightly() {
        try {
            housekeeping.run();
        } catch (RuntimeException failure) {
            log.error("Housekeeping failed; it will be tried again at the next run", failure);
        }
    }
}
