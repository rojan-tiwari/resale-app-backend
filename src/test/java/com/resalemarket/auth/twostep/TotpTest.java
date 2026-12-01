package com.resalemarket.auth.twostep;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class TotpTest {

    /** The key of RFC 6238 appendix B, for SHA-1. */
    private static final byte[] RFC_SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

    @Test
    void matchesTheTestVectorsOfRfc6238() {
        // The RFC lists eight digits; the six used here are the last six of them.
        assertThat(Totp.code(RFC_SECRET, Totp.stepAt(Instant.ofEpochSecond(59)))).isEqualTo("287082");
        assertThat(Totp.code(RFC_SECRET, Totp.stepAt(Instant.ofEpochSecond(1_111_111_109L)))).isEqualTo("081804");
        assertThat(Totp.code(RFC_SECRET, Totp.stepAt(Instant.ofEpochSecond(1_111_111_111L)))).isEqualTo("050471");
        assertThat(Totp.code(RFC_SECRET, Totp.stepAt(Instant.ofEpochSecond(1_234_567_890L)))).isEqualTo("005924");
        assertThat(Totp.code(RFC_SECRET, Totp.stepAt(Instant.ofEpochSecond(2_000_000_000L)))).isEqualTo("279037");
        assertThat(Totp.code(RFC_SECRET, Totp.stepAt(Instant.ofEpochSecond(20_000_000_000L)))).isEqualTo("353130");
    }

    @Test
    void aStepIsThirtySeconds() {
        assertThat(Totp.stepAt(Instant.ofEpochSecond(0))).isZero();
        assertThat(Totp.stepAt(Instant.ofEpochSecond(29))).isZero();
        assertThat(Totp.stepAt(Instant.ofEpochSecond(30))).isEqualTo(1);
    }

    @Test
    void theStepBeforeAndAfterAreAcceptedButNotTheOnesBeyond() {
        long now = 1_000_000;

        assertThat(Totp.match(RFC_SECRET, Totp.code(RFC_SECRET, now), now)).isEqualTo(now);
        assertThat(Totp.match(RFC_SECRET, Totp.code(RFC_SECRET, now - 1), now)).isEqualTo(now - 1);
        assertThat(Totp.match(RFC_SECRET, Totp.code(RFC_SECRET, now + 1), now)).isEqualTo(now + 1);
        assertThat(Totp.match(RFC_SECRET, Totp.code(RFC_SECRET, now - 2), now)).isEqualTo(-1);
        assertThat(Totp.match(RFC_SECRET, Totp.code(RFC_SECRET, now + 2), now)).isEqualTo(-1);
    }

    @Test
    void aWrongCodeAndAnotherSecretsCodeAreNoMatch() {
        long now = 1_000_000;
        String right = Totp.code(RFC_SECRET, now);
        String wrong = right.equals("000000") ? "000001" : "000000";

        assertThat(Totp.match(RFC_SECRET, wrong, now)).isEqualTo(-1);
        assertThat(Totp.match("another secret 0000".getBytes(StandardCharsets.US_ASCII), right, now)).isEqualTo(-1);
    }

    @Test
    void aCodeIsExactlySixDigits() {
        assertThat(Totp.looksLikeCode("123456")).isTrue();
        assertThat(Totp.looksLikeCode("000000")).isTrue();
        assertThat(Totp.looksLikeCode("12345")).isFalse();
        assertThat(Totp.looksLikeCode("1234567")).isFalse();
        assertThat(Totp.looksLikeCode("12345a")).isFalse();
        assertThat(Totp.looksLikeCode("")).isFalse();
    }
}
