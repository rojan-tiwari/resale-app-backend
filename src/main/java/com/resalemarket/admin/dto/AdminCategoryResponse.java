package com.resalemarket.admin.dto;

import com.resalemarket.category.dto.AdminCategoryView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "A category in the administrator's tree: hidden ones included, with how many live listings it holds")
public record AdminCategoryResponse(
        Integer id,
        @Schema(nullable = true) Integer parentId,
        String name,
        String slug,
        @Schema(nullable = true) String icon,
        @Schema(nullable = true) String description,
        int sortOrder,
        @Schema(description = "False when it is hidden from the pickers and the public pages") boolean active,
        @Schema(description = "Live listings filed under it; a top-level category counts every live listing filed in it, the ones of its "
                + "subcategories included") long liveListings,
        @Schema(description = "Its subcategories in display order; empty for a subcategory") List<AdminCategoryResponse> children) {

    public static AdminCategoryResponse of(AdminCategoryView view, long liveListings, List<AdminCategoryResponse> children) {
        return new AdminCategoryResponse(
                view.id(), view.parentId(), view.name(), view.slug(), view.icon(), view.description(), view.sortOrder(), view.active(), liveListings, children);
    }
}
