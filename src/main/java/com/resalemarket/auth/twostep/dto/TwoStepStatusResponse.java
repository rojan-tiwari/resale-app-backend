package com.resalemarket.auth.twostep.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Whether two-step sign-in protects the account")
public record TwoStepStatusResponse(
        @Schema(description = "A code from the authenticator app is asked for after the password") boolean enabled,
        @Schema(description = "Unused recovery codes; 0 while two-step is off", example = "10") int recoveryCodesLeft,
        @Schema(description = "The account is an administrator and the operator requires two-step for administrators") boolean required) {
}
