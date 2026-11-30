package com.resalemarket.category.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** A category as an administrator sees it: hidden ones included. */
@Schema(description = "A category as seen by an administrator")
public record AdminCategoryView(
        Integer id,
        @Schema(nullable = true) Integer parentId,
        String name,
        String slug,
        @Schema(nullable = true) String icon,
        @Schema(nullable = true) String description,
        int sortOrder,
        @Schema(description = "False when it is hidden from the pickers and the public pages") boolean active) {
}
