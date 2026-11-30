package com.resalemarket.report;

import com.resalemarket.common.ratelimit.RateLimit;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Report settings, bound from {@code app.report.*}.
 *
 * @param rateLimits how often one member may report
 */
@ConfigurationProperties(prefix = "app.report")
public record ReportProperties(@DefaultValue RateLimits rateLimits) {

    public ReportProperties {
        rateLimits = rateLimits != null ? rateLimits : new RateLimits(null);   // @DefaultValue only applies when binding from configuration
    }

    /**
     * @param file reports filed, per signed-in member: generous for a member who finds a few bad ads, too few for a script that
     *             reports a competitor's whole catalogue
     */
    public record RateLimits(RateLimit file) {

        public RateLimits {
            file = file != null ? file : new RateLimit(10, Duration.ofDays(1));
        }
    }
}
