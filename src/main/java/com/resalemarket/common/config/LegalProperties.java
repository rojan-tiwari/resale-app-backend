package com.resalemarket.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Who runs the site and which version of the terms people accept, bound from {@code app.legal.*}. Shown on the terms and privacy pages (through
 * {@code GET /api/v1/system/legal}) and recorded when somebody creates an account.
 *
 * @param operatorName the person or company that runs the marketplace, as named on the legal pages
 * @param contactEmail where people write about their data, the terms or a complaint. Required in production
 * @param termsVersion an identifier of the current terms and privacy notice, such as the date of the last change; change it when they change
 */
@ConfigurationProperties(prefix = "app.legal")
public record LegalProperties(
        @DefaultValue("ResaleMarket") String operatorName,
        @DefaultValue("") String contactEmail,
        @DefaultValue("2026-12-01") String termsVersion) {

    public LegalProperties {
        if (operatorName.isBlank()) {
            throw new IllegalArgumentException("app.legal.operator-name must not be blank.");
        }
        if (termsVersion.isBlank() || termsVersion.length() > 20) {
            throw new IllegalArgumentException("app.legal.terms-version must be 1 to 20 characters (it is stored with every account).");
        }
        if (!contactEmail.isBlank() && !contactEmail.matches(".+@.+\\..+")) {
            throw new IllegalArgumentException("app.legal.contact-email must be an e-mail address.");
        }
    }
}
