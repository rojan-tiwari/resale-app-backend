package com.resalemarket.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

@Schema(description = "Hiding a category or showing it again")
public record CategoryActiveRequest(@Schema(description = "false hides it from the pickers and the public pages; true shows it again") @NotNull Boolean active) {
}
