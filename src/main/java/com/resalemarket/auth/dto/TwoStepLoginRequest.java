package com.resalemarket.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "The second step of signing in: the challenge from the password step and the code")
public record TwoStepLoginRequest(
        @Schema(description = "The `challenge` the login answered with") @NotBlank @Size(max = 300, message = "is not a valid challenge") String challenge,
        @Schema(description = "Six digits from the authenticator app, or an unused recovery code", example = "123456")
                @NotBlank
                @Size(max = 32, message = "is not a valid code")
                String code) {

    public TwoStepLoginRequest {
        challenge = challenge == null ? null : challenge.strip();
    }

    /** Keeps the challenge and the code out of logs. */
    @Override
    public String toString() {
        return "TwoStepLoginRequest[]";
    }
}
