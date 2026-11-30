package com.resalemarket.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class AdminPropertiesTest {

    private static AdminProperties.Bootstrap bootstrap(String email, String password) {
        return new AdminProperties.Bootstrap(email, password, "Chief Admin");
    }

    @Test
    void nothingSetMeansNothingIsCreated() {
        assertThat(new AdminProperties(null).bootstrap().enabled()).isFalse();
        assertThat(bootstrap("", "").enabled()).isFalse();
        assertThat(bootstrap(null, null).enabled()).isFalse();
        assertThat(bootstrap("   ", "").enabled()).isFalse();
    }

    @Test
    void anAddressAndAStrongPasswordEnableIt() {
        AdminProperties.Bootstrap enabled = bootstrap("  admin@example.com ", "a-long-enough-password");

        assertThat(enabled.enabled()).isTrue();
        assertThat(enabled.email()).isEqualTo("admin@example.com");
        assertThat(enabled.displayName()).isEqualTo("Chief Admin");
    }

    @Test
    void theDisplayNameDefaultsToAdministrator() {
        assertThat(new AdminProperties.Bootstrap("a@example.com", "a-long-enough-password", " ").displayName()).isEqualTo("Administrator");
    }

    @Test
    void theAddressAndThePasswordMustComeTogether() {
        assertThatThrownBy(() -> bootstrap("admin@example.com", "")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("together");
        assertThatThrownBy(() -> bootstrap("", "a-long-enough-password")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("together");
    }

    @Test
    void aWeakPasswordStopsTheStartUpWithoutRevealingIt() {
        assertThatThrownBy(() -> bootstrap("admin@example.com", "short-pass1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least 12")
                .hasMessageNotContaining("short-pass1");
        assertThatCode(() -> bootstrap("admin@example.com", "exactly12chr")).doesNotThrowAnyException();
    }

    @Test
    void aPasswordBCryptCannotHashStopsTheStartUp() {
        String tooManyBytes = "न".repeat(25);   // 25 characters, 75 bytes in UTF-8

        assertThatThrownBy(() -> bootstrap("admin@example.com", tooManyBytes)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("72 bytes");
        assertThatCode(() -> bootstrap("admin@example.com", "न".repeat(24))).doesNotThrowAnyException();
    }

    @Test
    void anAddressThatIsNotAnAddressStopsTheStartUp() {
        assertThatThrownBy(() -> bootstrap("not-an-address", "a-long-enough-password")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("e-mail");
        assertThatThrownBy(() -> bootstrap("a@" + "b".repeat(260) + ".com", "a-long-enough-password")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aSillyDisplayNameStopsTheStartUp() {
        assertThatThrownBy(() -> new AdminProperties.Bootstrap("a@example.com", "a-long-enough-password", "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AdminProperties.Bootstrap("a@example.com", "a-long-enough-password", "n".repeat(81))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void thePasswordNeverAppearsInTheTextForm() {
        assertThat(bootstrap("admin@example.com", "a-long-enough-password").toString()).doesNotContain("a-long-enough-password").doesNotContain("admin@example.com");
    }
}
