package com.resalemarket.auth.twostep.dto;

import com.resalemarket.common.validation.MaxUtf8Bytes;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

@Schema(description = "Starts setting up two-step sign-in; the password proves it is the owner at the keyboard")
public record TwoStepSetupRequest(
        @Schema(accessMode = Schema.AccessMode.WRITE_ONLY) @NotBlank @MaxUtf8Bytes(72) String currentPassword) {

    /** Keeps the password out of logs. */
    @Override
    public String toString() {
        return "TwoStepSetupRequest[]";
    }
}
