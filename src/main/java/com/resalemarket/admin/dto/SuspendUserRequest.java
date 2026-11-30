package com.resalemarket.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Suspending an account")
public record SuspendUserRequest(
        @Schema(description = "Why; kept in the audit trail and shown to administrators", example = "Repeated scam listings") @NotBlank
                @Size(max = 500, message = "must be at most 500 characters")
                String reason) {

    public SuspendUserRequest {
        reason = reason == null ? null : reason.strip();
    }
}
