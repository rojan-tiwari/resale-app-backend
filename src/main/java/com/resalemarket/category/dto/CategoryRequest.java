package com.resalemarket.category.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "Creating or editing a category")
public record CategoryRequest(
        @Schema(description = "The top-level category to add a subcategory to; leave out for a top-level category. Cannot be changed afterwards.", nullable = true)
                Integer parentId,
        @Schema(example = "Toys & Games") @NotBlank @Size(min = 2, max = 100, message = "must be between 2 and 100 characters") String name,
        @Schema(description = "The category's address, lower-case letters, digits and hyphens. Made from the name when left out (when creating) "
                + "or kept as it is (when editing).", example = "toys-games", nullable = true)
                @Size(min = 2, max = 120, message = "must be between 2 and 120 characters")
                @Pattern(regexp = "[a-z0-9]+(-[a-z0-9]+)*", message = "may only have lower-case letters, digits and single hyphens between them")
                String slug,
        @Schema(description = "Icon key the web app maps to a drawing", example = "gamepad", nullable = true)
                @Size(max = 50, message = "must be at most 50 characters") String icon,
        @Schema(nullable = true) @Size(max = 300, message = "must be at most 300 characters") String description,
        @Schema(description = "Position among its siblings, lowest first; goes last when left out when creating, unchanged when editing", nullable = true)
                @Min(value = 0, message = "must not be negative") @Max(value = 100000, message = "must be at most 100000") Integer sortOrder) {

    public CategoryRequest {
        name = name == null ? null : name.strip();
        slug = slug == null || slug.isBlank() ? null : slug.strip();
        icon = icon == null || icon.isBlank() ? null : icon.strip();
        description = description == null || description.isBlank() ? null : description.strip();
    }
}
