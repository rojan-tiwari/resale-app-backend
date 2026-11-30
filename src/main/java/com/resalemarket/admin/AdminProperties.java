package com.resalemarket.admin;

import java.nio.charset.StandardCharsets;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Administration settings, bound from {@code app.admin.*}.
 *
 * @param bootstrap the first administrator account, created at start-up when both its address and password are given
 */
@ConfigurationProperties(prefix = "app.admin")
public record AdminProperties(@DefaultValue Bootstrap bootstrap) {

    public AdminProperties {
        bootstrap = bootstrap != null ? bootstrap : new Bootstrap(null, null, null);   // @DefaultValue only applies when binding from configuration
    }

    /**
     * The account is created once, when no account has this address. Nothing changes if it already exists: the password here is
     * never applied to an existing account and an existing member is never promoted, so this cannot be used to take an account
     * over by editing the environment.
     *
     * @param email       the address to sign in with; empty (the default) means "create nothing"
     * @param password    at least 12 characters and at most 72 bytes; given together with the address or not at all
     * @param displayName shown to members next to the administrator's name
     */
    public record Bootstrap(String email, String password, String displayName) {

        public static final int MIN_PASSWORD_LENGTH = 12;

        /** BCrypt refuses longer passwords (the same limit as registration, counted in bytes). */
        static final int BCRYPT_MAX_BYTES = 72;

        public Bootstrap {
            email = email == null ? "" : email.strip();
            password = password == null ? "" : password;
            displayName = displayName == null || displayName.isBlank() ? "Administrator" : displayName.strip();
            if (email.isEmpty() != password.isEmpty()) {
                throw new IllegalArgumentException(
                        "app.admin.bootstrap.email (ADMIN_EMAIL) and app.admin.bootstrap.password (ADMIN_PASSWORD) must be set together.");
            }
            if (!email.isEmpty()) {
                validate(email, password, displayName);
            }
        }

        public boolean enabled() {
            return !email.isEmpty();
        }

        private static void validate(String email, String password, String displayName) {
            if (email.length() > 254 || !email.matches(".+@.+\\..+")) {
                throw new IllegalArgumentException("app.admin.bootstrap.email (ADMIN_EMAIL) must be a valid e-mail address.");
            }
            if (password.codePointCount(0, password.length()) < MIN_PASSWORD_LENGTH) {
                throw new IllegalArgumentException(
                        "app.admin.bootstrap.password (ADMIN_PASSWORD) must be at least " + MIN_PASSWORD_LENGTH + " characters.");
            }
            if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
                throw new IllegalArgumentException(
                        "app.admin.bootstrap.password (ADMIN_PASSWORD) must be at most " + BCRYPT_MAX_BYTES + " bytes in UTF-8.");
            }
            if (displayName.length() < 2 || displayName.length() > 80) {
                throw new IllegalArgumentException("app.admin.bootstrap.display-name must be between 2 and 80 characters.");
            }
        }

        /** Keeps the password out of logs and error messages. */
        @Override
        public String toString() {
            return "Bootstrap[enabled=" + enabled() + "]";
        }
    }
}
