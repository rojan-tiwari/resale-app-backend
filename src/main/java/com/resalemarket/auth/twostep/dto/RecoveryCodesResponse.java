package com.resalemarket.auth.twostep.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Single-use codes for signing in without the phone. Shown once: they are stored only as hashes and cannot be shown again.")
public record RecoveryCodesResponse(@Schema(example = "[\"ABCDE-FGHJK\"]") List<String> recoveryCodes) {

    /** Keeps the codes out of logs. */
    @Override
    public String toString() {
        return "RecoveryCodesResponse[count=" + recoveryCodes.size() + "]";
    }
}
