package com.resalemarket.system;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Who runs the marketplace and which version of the terms applies, for the terms and privacy pages")
public record LegalResponse(
        @Schema(example = "ResaleMarket") String operatorName,
        @Schema(description = "Where to write about data, the terms or a complaint; empty when the operator has not set it", example = "privacy@example.com")
                String contactEmail,
        @Schema(description = "Identifier of the current terms and privacy notice", example = "2026-12-01") String termsVersion) {
}
