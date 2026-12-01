package com.resalemarket.auth.twostep;

import com.resalemarket.common.config.JwtProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Keeps the authenticator secrets unreadable in the database (AES-256-GCM, each value bound to its account so a row copied to another account
 * does not decrypt) and makes the keyed hashes of the recovery codes and the sign-in challenges. One key serves all three through separate,
 * derived sub-keys.
 */
@Component
class SecretVault {

    private static final Logger log = LoggerFactory.getLogger(SecretVault.class);
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecureRandom random = new SecureRandom();
    private final byte[] encryptionKey;
    private final byte[] hashKey;
    private final byte[] challengeKey;

    SecretVault(TwoStepProperties properties, JwtProperties jwt) {
        byte[] master;
        if (properties.encryptionKey().isBlank()) {
            master = hmac(jwt.secret().getBytes(StandardCharsets.UTF_8), "two-step-master-key-v1");
            log.warn("app.auth.two-step.encryption-key (TWO_STEP_ENCRYPTION_KEY) is not set: the key is derived from the JWT secret. "
                    + "Set a key of its own before production, so that changing JWT_SECRET does not lock people with two-step out.");
        } else {
            try {
                master = Base64.getDecoder().decode(properties.encryptionKey().strip());
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("app.auth.two-step.encryption-key must be base64 (generate one with: openssl rand -base64 32).");
            }
            if (master.length != 32) {
                throw new IllegalArgumentException("app.auth.two-step.encryption-key must decode to exactly 32 bytes (generate one with: openssl rand -base64 32).");
            }
        }
        this.encryptionKey = hmac(master, "secret-encryption-v1");
        this.hashKey = hmac(master, "recovery-code-hash-v1");
        this.challengeKey = hmac(master, "sign-in-challenge-v1");
    }

    String encrypt(byte[] secret, UUID userId) {
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(encryptionKey, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(userId.toString().getBytes(StandardCharsets.UTF_8));
            byte[] encrypted = cipher.doFinal(secret);
            byte[] stored = new byte[IV_BYTES + encrypted.length];
            System.arraycopy(iv, 0, stored, 0, IV_BYTES);
            System.arraycopy(encrypted, 0, stored, IV_BYTES, encrypted.length);
            return Base64.getEncoder().encodeToString(stored);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("The authenticator secret could not be encrypted", ex);
        }
    }

    /** @throws IllegalStateException if the value was tampered with, belongs to another account, or was made with another key */
    byte[] decrypt(String stored, UUID userId) {
        try {
            byte[] bytes = Base64.getDecoder().decode(stored);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(encryptionKey, "AES"), new GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES));
            cipher.updateAAD(userId.toString().getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(bytes, IV_BYTES, bytes.length - IV_BYTES);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new IllegalStateException("The authenticator secret could not be decrypted (wrong key, or the row was changed)", ex);
        }
    }

    /** The stored form of a recovery code: a keyed hash, hex. */
    String hashRecoveryCode(String normalisedCode) {
        return HexFormat.of().formatHex(hmac(hashKey, normalisedCode));
    }

    byte[] sign(String payload) {
        return hmac(challengeKey, payload);
    }

    private static byte[] hmac(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Every Java platform has HmacSHA256", ex);
        }
    }
}
