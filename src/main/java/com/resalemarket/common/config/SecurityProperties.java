package com.resalemarket.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings of the protection every response carries, bound from {@code app.security.*}.
 *
 * @param contentSecurityPolicy the {@code Content-Security-Policy} sent with every API response. The API only ever answers with JSON, pictures
 *                              and error documents, so the default forbids loading anything and forbids being framed. Empty switches the header off;
 *                              the development profile does that, because Swagger UI (development only) needs scripts of its own. A response that
 *                              sets its own policy (a photo: {@code default-src 'none'; sandbox}) keeps it.
 */
@ConfigurationProperties(prefix = "app.security")
public record SecurityProperties(@DefaultValue("default-src 'none'; frame-ancestors 'none'") String contentSecurityPolicy) {

    public SecurityProperties {
        contentSecurityPolicy = contentSecurityPolicy == null ? "" : contentSecurityPolicy.strip();
    }

    public boolean hasContentSecurityPolicy() {
        return !contentSecurityPolicy.isEmpty();
    }
}
