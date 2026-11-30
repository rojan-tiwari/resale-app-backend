package com.resalemarket.category.dto;

/** What an edit changed: the category as it was and as it is now, for the audit trail. */
public record CategoryUpdate(AdminCategoryView before, AdminCategoryView after) {
}
