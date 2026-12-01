package com.resalemarket.auth.twostep;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Time-based one-time passwords, RFC 6238 with the settings every authenticator app understands: HMAC-SHA1, 6 digits, 30-second steps.
 * (SHA-1 is not weak here: it is only the keyed pseudo-random function of the standard, and the apps support nothing else reliably.)
 */
final class Totp {

    static final int DIGITS = 6;
    static final long STEP_SECONDS = 30;
    /** One step before and one after the current one are accepted, for a phone whose clock is a few seconds off. */
    static final int WINDOW = 1;

    private static final int MODULUS = 1_000_000;

    private Totp() {
    }

    static long stepAt(Instant time) {
        return time.getEpochSecond() / STEP_SECONDS;
    }

    static String code(byte[] secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24) | ((hash[offset + 1] & 0xFF) << 16) | ((hash[offset + 2] & 0xFF) << 8) | (hash[offset + 3] & 0xFF);
            return String.format("%0" + DIGITS + "d", binary % MODULUS);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Every Java platform has HmacSHA1", ex);
        }
    }

    /**
     * The time step the candidate belongs to, within {@link #WINDOW} of {@code nowStep}, or {@code -1} when it matches none. All the steps in the
     * window are compared whatever the outcome, and each comparison takes the same time, so the answer leaks nothing through its timing.
     */
    static long match(byte[] secret, String candidate, long nowStep) {
        byte[] given = candidate.getBytes(StandardCharsets.UTF_8);
        long matched = -1;
        for (long step = Math.max(0, nowStep - WINDOW); step <= nowStep + WINDOW; step++) {
            if (MessageDigest.isEqual(code(secret, step).getBytes(StandardCharsets.UTF_8), given)) {
                matched = step;
            }
        }
        return matched;
    }

    /** Six digits and nothing else. */
    static boolean looksLikeCode(String candidate) {
        if (candidate.length() != DIGITS) {
            return false;
        }
        for (int i = 0; i < candidate.length(); i++) {
            if (candidate.charAt(i) < '0' || candidate.charAt(i) > '9') {
                return false;
            }
        }
        return true;
    }
}
