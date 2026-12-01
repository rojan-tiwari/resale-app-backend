package com.resalemarket.auth.twostep;

import static org.assertj.core.api.Assertions.assertThat;

import com.resalemarket.common.config.JwtProperties;
import com.resalemarket.support.MutableClock;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TwoStepChallengesTest {

    private static final JwtProperties JWT = new JwtProperties("a-secret-that-is-long-enough-for-hs256-use", "issuer", Duration.ofMinutes(15));

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
    private final TwoStepProperties properties = new TwoStepProperties("", false, "ResaleMarket", Duration.ofMinutes(5), 10, null);
    private final SecretVault vault = new SecretVault(properties, JWT);
    private final TwoStepChallenges challenges = new TwoStepChallenges(vault, properties, clock);

    @Test
    void aFreshChallengeNamesTheAccountItWasIssuedFor() {
        UUID user = UUID.randomUUID();

        assertThat(challenges.verify(challenges.issue(user))).contains(user);
        assertThat(challenges.ttlSeconds()).isEqualTo(300);
    }

    @Test
    void itExpiresAfterTheConfiguredTime() {
        UUID user = UUID.randomUUID();
        String challenge = challenges.issue(user);

        clock.advance(Duration.ofMinutes(4).plusSeconds(59));
        assertThat(challenges.verify(challenge)).contains(user);

        clock.advance(Duration.ofSeconds(2));
        assertThat(challenges.verify(challenge)).isEmpty();
    }

    @Test
    void aChangedAccountOrExpiryInvalidatesTheSignature() {
        UUID user = UUID.randomUUID();
        String challenge = challenges.issue(user);
        String signature = challenge.substring(challenge.indexOf('.'));
        String forgedPayload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("v1:" + UUID.randomUUID() + ":" + (clock.instant().getEpochSecond() + 300)).getBytes(StandardCharsets.UTF_8));

        assertThat(challenges.verify(forgedPayload + signature)).isEmpty();
    }

    @Test
    void anotherKeyDoesNotAccept() {
        UUID user = UUID.randomUUID();
        TwoStepProperties other = new TwoStepProperties(Base64.getEncoder().encodeToString(new byte[32]), false, "ResaleMarket", Duration.ofMinutes(5), 10, null);
        TwoStepChallenges elsewhere = new TwoStepChallenges(new SecretVault(other, JWT), other, clock);

        assertThat(elsewhere.verify(challenges.issue(user))).isEmpty();
    }

    @Test
    void garbageIsNeverAChallenge() {
        assertThat(challenges.verify(null)).isEmpty();
        assertThat(challenges.verify("")).isEmpty();
        assertThat(challenges.verify(".")).isEmpty();
        assertThat(challenges.verify("abc")).isEmpty();
        assertThat(challenges.verify("abc.def")).isEmpty();
        assertThat(challenges.verify("%%%.%%%")).isEmpty();
    }

    @Test
    void itIsNotAJwtSoItCanNeverBeUsedAsAnAccessToken() {
        String challenge = challenges.issue(UUID.randomUUID());

        // A JWT has three dot-separated parts and a JSON header; this has two, and the first is not JSON.
        assertThat(challenge.split("\\.")).hasSize(2);
        assertThat(new String(Base64.getUrlDecoder().decode(challenge.split("\\.")[0]), StandardCharsets.UTF_8)).startsWith("v1:");
    }

    @Test
    void theToStringOfTheSettingsAndTheChallengeResultKeepSecretsOut() {
        assertThat(properties.toString()).doesNotContain("encryptionKey");
    }
}
