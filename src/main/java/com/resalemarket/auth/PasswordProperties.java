package com.resalemarket.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The optional check of a new password against published data breaches, bound from {@code app.auth.password.*}.
 *
 * <p>It uses the "range" service of Have I Been Pwned (k-anonymity): only the first five characters of the password's SHA-1 hash
 * leave the server, never the password and never enough to find it. It needs an outgoing HTTPS connection, which is why it is off
 * until the operator switches it on, and it <b>fails open</b>: when the service is slow or unreachable the password is accepted
 * (the local rules in {@link com.resalemarket.common.validation.PasswordPolicy} still apply), because a third party's outage must
 * not stop people from signing up.
 *
 * @param breachCheck        whether new passwords are looked up
 * @param breachCheckUrl     the range endpoint; the five-character prefix is appended to it
 * @param breachCheckTimeout the longest the whole look-up may take
 */
@ConfigurationProperties(prefix = "app.auth.password")
public record PasswordProperties(
        @DefaultValue("false") boolean breachCheck,
        @DefaultValue("https://api.pwnedpasswords.com/range/") String breachCheckUrl,
        @DefaultValue("3s") Duration breachCheckTimeout) {

    public PasswordProperties {
        if (breachCheckTimeout.isZero() || breachCheckTimeout.isNegative()) {
            throw new IllegalArgumentException("app.auth.password.breach-check-timeout must be positive.");
        }
        // Plain http only to this very machine (a test double, a local mirror of the list); never across a network.
        boolean local = breachCheckUrl.startsWith("http://127.0.0.1") || breachCheckUrl.startsWith("http://localhost");
        if (breachCheck && !breachCheckUrl.startsWith("https://") && !local) {
            throw new IllegalArgumentException("app.auth.password.breach-check-url must be an https:// address.");
        }
    }
}
