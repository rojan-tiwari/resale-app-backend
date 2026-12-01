package com.resalemarket.auth.twostep.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The secret to put into the authenticator app. Shown once; two-step is not in force until a code from the app is confirmed.")
public record TwoStepSetupResponse(
        @Schema(description = "The setup key in Base32, for typing into the app", example = "JBSWY3DPEHPK3PXP") String secret,
        @Schema(description = "The same as an otpauth:// link, which an app on the same phone opens directly") String otpauthUri) {

    /** Keeps the secret out of logs. */
    @Override
    public String toString() {
        return "TwoStepSetupResponse[]";
    }
}
