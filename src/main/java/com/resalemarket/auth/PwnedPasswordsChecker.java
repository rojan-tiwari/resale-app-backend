package com.resalemarket.auth;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Looks a password up in the Have I Been Pwned range service. SHA-1 is not used here to protect anything: it is the hash the
 * service is indexed by. The service answers with every known suffix for the five-character prefix (padded with fake entries
 * of count 0, so the size of the answer says nothing either), and the comparison happens here.
 */
@Component
class PwnedPasswordsChecker implements BreachedPasswordChecker {

    private static final Logger log = LoggerFactory.getLogger(PwnedPasswordsChecker.class);

    private final PasswordProperties properties;
    private final HttpClient client;

    PwnedPasswordsChecker(PasswordProperties properties) {
        this.properties = properties;
        // Not built at all while the check is off.
        this.client = properties.breachCheck() ? HttpClient.newBuilder().connectTimeout(properties.breachCheckTimeout()).build() : null;
    }

    @Override
    public boolean isBreached(String password) {
        if (!properties.breachCheck()) {
            return false;
        }
        try {
            String hash = sha1(password);
            String prefix = hash.substring(0, 5);
            String suffix = hash.substring(5);
            HttpRequest request = HttpRequest.newBuilder(URI.create(properties.breachCheckUrl() + prefix))
                    .timeout(properties.breachCheckTimeout())
                    .header("Add-Padding", "true")
                    .header("User-Agent", "resale-market-password-check")
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                log.warn("The leaked-password service answered {}; the password was not checked against it", response.statusCode());
                return false;
            }
            return response.body().lines().anyMatch(line -> matches(line, suffix));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("The leaked-password check was interrupted; the password was not checked against it");
            return false;
        } catch (IOException | RuntimeException ex) {
            // Only the type: a message can carry the address that was called. Failing open is deliberate (see PasswordProperties).
            log.warn("The leaked-password service could not be reached ({}); the password was not checked against it", ex.getClass().getSimpleName());
            return false;
        }
    }

    /** A line is {@code SUFFIX:COUNT}; a count of 0 is padding. */
    private static boolean matches(String line, String suffix) {
        int colon = line.indexOf(':');
        if (colon != suffix.length() || !line.regionMatches(true, 0, suffix, 0, suffix.length())) {
            return false;
        }
        try {
            return Long.parseLong(line.substring(colon + 1).strip()) > 0;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private static String sha1(String password) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(password.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().withUpperCase().formatHex(digest).toUpperCase(Locale.ROOT);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Every Java platform has SHA-1", ex);
        }
    }
}
