package com.resalemarket.auth.twostep.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "The six digits the authenticator app shows")
public record TwoStepCodeRequest(
        @Schema(example = "123456") @NotBlank @Size(max = 32, message = "is not a valid code") String code) {

    /** Keeps the code out of logs. */
    @Override
    public String toString() {
        return "TwoStepCodeRequest[]";
    }
}
