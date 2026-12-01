package com.resalemarket.auth.twostep;

import com.resalemarket.common.ratelimit.RateLimit;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Two-step sign-in settings, bound from {@code app.auth.two-step.*}.
 *
 * @param encryptionKey    base64 of 32 random bytes ({@code openssl rand -base64 32}): encrypts the authenticator secrets and keys the hash of the
 *                         recovery codes. <b>Required in production</b> (the profile has no default). Left empty elsewhere, a key is derived from the JWT
 *                         secret, which is fine for development but means that rotating {@code JWT_SECRET} would lock everybody with two-step out
 * @param requireForAdmins administrators must have two-step sign-in switched on to use the administration area (they are sent to the setup page)
 * @param issuer           the name shown in the authenticator app
 * @param challengeTtl     how long a person has, after the password, to enter the code
 * @param recoveryCodes    how many recovery codes are made
 * @param rateLimits       how often codes and passwords may be tried
 */
@ConfigurationProperties(prefix = "app.auth.two-step")
public record TwoStepProperties(
        @DefaultValue("") String encryptionKey,
        @DefaultValue("false") boolean requireForAdmins,
        @DefaultValue("ResaleMarket") String issuer,
        @DefaultValue("5m") Duration challengeTtl,
        @DefaultValue("10") int recoveryCodes,
        @DefaultValue RateLimits rateLimits) {

    public TwoStepProperties {
        if (challengeTtl.isZero() || challengeTtl.isNegative()) {
            throw new IllegalArgumentException("app.auth.two-step.challenge-ttl must be positive.");
        }
        if (recoveryCodes < 1 || recoveryCodes > 20) {
            throw new IllegalArgumentException("app.auth.two-step.recovery-codes must be between 1 and 20.");
        }
        if (issuer.isBlank() || issuer.contains(":")) {
            throw new IllegalArgumentException("app.auth.two-step.issuer must be a name without a colon.");
        }
    }

    /**
     * @param verify codes tried at sign-in, per account (a wrong one also counts towards the account lock-out)
     * @param manage password and code attempts on the setup screen, per signed-in account
     */
    public record RateLimits(RateLimit verify, RateLimit manage) {

        public RateLimits {
            verify = verify != null ? verify : new RateLimit(8, Duration.ofMinutes(10));
            manage = manage != null ? manage : new RateLimit(8, Duration.ofMinutes(15));
        }
    }

    /** Keeps the key out of logs and actuator output. */
    @Override
    public String toString() {
        return "TwoStepProperties[requireForAdmins=" + requireForAdmins + ", issuer=" + issuer + "]";
    }
}
