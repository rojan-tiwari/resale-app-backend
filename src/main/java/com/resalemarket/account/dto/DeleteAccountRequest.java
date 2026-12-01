package com.resalemarket.account.dto;

import com.resalemarket.common.validation.MaxUtf8Bytes;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Deletes the signed-in account for good. The password proves it is the owner at the keyboard; with two-step sign-in a current code is needed too.")
public record DeleteAccountRequest(
        @Schema(accessMode = Schema.AccessMode.WRITE_ONLY) @NotBlank @MaxUtf8Bytes(72) String currentPassword,
        @Schema(description = "Six digits from the app, or an unused recovery code; only needed when two-step sign-in is on", nullable = true)
                @Size(max = 32, message = "is not a valid code")
                String code) {

    /** Keeps the password and the code out of logs. */
    @Override
    public String toString() {
        return "DeleteAccountRequest[]";
    }
}
