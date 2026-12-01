package com.resalemarket.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class LegalPropertiesTest {

    @Test
    void sensibleValuesAreAccepted() {
        LegalProperties legal = new LegalProperties("Rojan Traders", "privacy@resalemarket.example", "2026-12-01");

        assertThat(legal.operatorName()).isEqualTo("Rojan Traders");
        assertThat(new LegalProperties("ResaleMarket", "", "v1").contactEmail()).isEmpty();
    }

    @Test
    void aBlankNameAnOverlongVersionAndAMalformedAddressAreRefusedAtStartUp() {
        assertThatThrownBy(() -> new LegalProperties(" ", "", "v1")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("operator-name");
        assertThatThrownBy(() -> new LegalProperties("X", "", "")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("terms-version");
        assertThatThrownBy(() -> new LegalProperties("X", "", "x".repeat(21))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LegalProperties("X", "not an address", "v1")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("contact-email");
    }
}
