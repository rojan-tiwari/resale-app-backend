package com.resalemarket.auth.twostep;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.resalemarket.common.config.JwtProperties;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SecretVaultTest {

    private static final JwtProperties JWT = new JwtProperties("a-secret-that-is-long-enough-for-hs256-use", "issuer", Duration.ofMinutes(15));
    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

    private static SecretVault vault(String key) {
        return new SecretVault(new TwoStepProperties(key, false, "ResaleMarket", Duration.ofMinutes(5), 10, null), JWT);
    }

    @Test
    void whatIsEncryptedComesBackAndIsNotReadableInBetween() {
        SecretVault vault = vault(KEY);
        UUID user = UUID.randomUUID();
        byte[] secret = "12345678901234567890".getBytes();

        String stored = vault.encrypt(secret, user);

        assertThat(stored).doesNotContain("12345678901234567890");
        assertThat(vault.decrypt(stored, user)).isEqualTo(secret);
    }

    @Test
    void everyEncryptionOfTheSameSecretLooksDifferent() {
        SecretVault vault = vault(KEY);
        UUID user = UUID.randomUUID();

        assertThat(vault.encrypt(new byte[20], user)).isNotEqualTo(vault.encrypt(new byte[20], user));
    }

    @Test
    void aRowCopiedToAnotherAccountOrChangedDoesNotDecrypt() {
        SecretVault vault = vault(KEY);
        UUID owner = UUID.randomUUID();
        String stored = vault.encrypt(new byte[20], owner);
        byte[] bytes = Base64.getDecoder().decode(stored);
        bytes[bytes.length - 1] ^= 1;

        assertThatThrownBy(() -> vault.decrypt(stored, UUID.randomUUID())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> vault.decrypt(Base64.getEncoder().encodeToString(bytes), owner)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> vault.decrypt("not base64 at all !", owner)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void anotherKeyCannotRead() {
        UUID user = UUID.randomUUID();
        String stored = vault(KEY).encrypt(new byte[20], user);
        String otherKey = Base64.getEncoder().encodeToString(new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32});

        assertThatThrownBy(() -> vault(otherKey).decrypt(stored, user)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void withoutAKeyOneIsDerivedFromTheJwtSecretAndStaysTheSame() {
        UUID user = UUID.randomUUID();
        String stored = vault("").encrypt("secret-secret-secret!".getBytes(), user);

        assertThat(vault("").decrypt(stored, user)).isEqualTo("secret-secret-secret!".getBytes());
    }

    @Test
    void aKeyThatIsNotThirtyTwoBytesOfBase64IsRefusedAtStartUp() {
        assertThatThrownBy(() -> vault(Base64.getEncoder().encodeToString(new byte[16]))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("32 bytes");
        assertThatThrownBy(() -> vault("this is not base64!")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("base64");
    }

    @Test
    void recoveryCodesAreHashedWithAKeyOfTheServer() {
        String hash = vault(KEY).hashRecoveryCode("ABCDEFGHJK");

        assertThat(hash).hasSize(64).matches("[0-9a-f]+").doesNotContain("ABCDEFGHJK");
        assertThat(vault(KEY).hashRecoveryCode("ABCDEFGHJK")).isEqualTo(hash);
        assertThat(vault(Base64.getEncoder().encodeToString(new byte[] {9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9})).hashRecoveryCode("ABCDEFGHJK"))
                .isNotEqualTo(hash);
    }

    @Test
    void theSettingsDoNotPrintTheKey() {
        assertThat(new TwoStepProperties(KEY, true, "ResaleMarket", Duration.ofMinutes(5), 10, null).toString()).doesNotContain(KEY);
    }
}
