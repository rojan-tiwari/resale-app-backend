package com.resalemarket.auth.twostep.dto;

import com.resalemarket.common.validation.MaxUtf8Bytes;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "A change to the two-step settings: the password and a current code (or an unused recovery code) are both needed")
public record TwoStepProtectedRequest(
        @Schema(accessMode = Schema.AccessMode.WRITE_ONLY) @NotBlank @MaxUtf8Bytes(72) String currentPassword,
        @Schema(description = "Six digits from the app, or a recovery code such as ABCDE-FGHJK", example = "123456")
                @NotBlank
                @Size(max = 32, message = "is not a valid code")
                String code) {

    /** Keeps the password and the code out of logs. */
    @Override
    public String toString() {
        return "TwoStepProtectedRequest[]";
    }
}
