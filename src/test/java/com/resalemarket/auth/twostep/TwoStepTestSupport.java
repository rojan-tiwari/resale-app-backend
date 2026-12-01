package com.resalemarket.auth.twostep;

import java.time.Instant;

/** Lets tests of other packages work with authenticator codes without the package-private TOTP classes becoming public. */
public final class TwoStepTestSupport {

    private TwoStepTestSupport() {
    }

    /** The key shown on the setup screen, as bytes. */
    public static byte[] decode(String base32Secret) {
        return Base32.decode(base32Secret);
    }

    /** The code the authenticator app shows right now. */
    public static String currentCode(byte[] secret) {
        return Totp.code(secret, Totp.stepAt(Instant.now()));
    }

    /** The code of the next 30-second step: still accepted (one step either way is), and later than the one used to turn two-step on. */
    public static String nextCode(byte[] secret) {
        return Totp.code(secret, Totp.stepAt(Instant.now()) + 1);
    }
}
