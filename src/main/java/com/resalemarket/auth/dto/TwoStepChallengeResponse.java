package com.resalemarket.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The password was right, but the account has two-step sign-in: send the code with this challenge to `/auth/login/two-step`. No session exists yet.")
public record TwoStepChallengeResponse(
        @Schema(description = "Always true: tells this answer apart from a signed-in session") boolean twoStepRequired,
        @Schema(description = "Proof that the password step was passed; useless without a code") String challenge,
        @Schema(description = "Seconds the challenge is good for", example = "300") long expiresIn) {

    /** Keeps the challenge out of logs. */
    @Override
    public String toString() {
        return "TwoStepChallengeResponse[]";
    }
}
