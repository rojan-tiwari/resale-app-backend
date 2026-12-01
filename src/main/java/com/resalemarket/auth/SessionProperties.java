package com.resalemarket.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How long a sign-in may last in all, bound from {@code app.auth.session.*}.
 *
 * <p>A refresh token is renewed at every use ({@code app.auth.refresh-token-ttl} after the last one), so somebody who keeps coming back would never be
 * signed out, and a stolen session that is kept busy would live for ever. {@code maxAge} is the absolute limit: from the moment of the sign-in, no
 * session lasts longer, however active; after it the person signs in again.
 *
 * @param maxAge the longest a session may last, counted from the sign-in
 */
@ConfigurationProperties(prefix = "app.auth.session")
public record SessionProperties(@DefaultValue("90d") Duration maxAge) {

    public SessionProperties {
        if (maxAge.isZero() || maxAge.isNegative()) {
            throw new IllegalArgumentException("app.auth.session.max-age must be positive.");
        }
    }
}
