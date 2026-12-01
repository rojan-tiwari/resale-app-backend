package com.resalemarket.auth.twostep;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The proof, after a correct password, that the first step was passed: {@code base64url(v1:<account>:<expiry>)} + {@code .} + {@code base64url(HMAC)}.
 * Deliberately <b>not</b> a JWT: the API accepts any validly signed JWT as an access token, and this must never be one. It only means something to
 * the second-step endpoint, expires after a few minutes, and is useless without a valid code.
 */
@Component
public class TwoStepChallenges {

    private static final String VERSION = "v1";

    private final SecretVault vault;
    private final TwoStepProperties properties;
    private final Clock clock;

    TwoStepChallenges(SecretVault vault, TwoStepProperties properties, Clock clock) {
        this.vault = vault;
        this.properties = properties;
        this.clock = clock;
    }

    public String issue(UUID userId) {
        long expires = clock.instant().plus(properties.challengeTtl()).getEpochSecond();
        String payload = VERSION + ":" + userId + ":" + expires;
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        return encoder.encodeToString(payload.getBytes(StandardCharsets.UTF_8)) + "." + encoder.encodeToString(vault.sign(payload));
    }

    public long ttlSeconds() {
        return properties.challengeTtl().toSeconds();
    }

    /** The account the challenge was issued for, or empty when it is malformed, forged or expired. */
    public Optional<UUID> verify(String challenge) {
        if (challenge == null) {
            return Optional.empty();
        }
        int dot = challenge.indexOf('.');
        if (dot < 1 || dot == challenge.length() - 1) {
            return Optional.empty();
        }
        try {
            String payload = new String(Base64.getUrlDecoder().decode(challenge.substring(0, dot)), StandardCharsets.UTF_8);
            byte[] signature = Base64.getUrlDecoder().decode(challenge.substring(dot + 1));
            if (!MessageDigest.isEqual(signature, vault.sign(payload))) {
                return Optional.empty();
            }
            String[] parts = payload.split(":");
            if (parts.length != 3 || !VERSION.equals(parts[0]) || Long.parseLong(parts[2]) <= clock.instant().getEpochSecond()) {
                return Optional.empty();
            }
            return Optional.of(UUID.fromString(parts[1]));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }
}
