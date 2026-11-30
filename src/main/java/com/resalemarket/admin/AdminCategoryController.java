package com.resalemarket.admin;

import com.resalemarket.admin.dto.AdminCategoryResponse;
import com.resalemarket.admin.dto.CategoryActiveRequest;
import com.resalemarket.category.dto.CategoryRequest;
import com.resalemarket.common.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Category management for administrators. Closed to everybody else by URL and by role; responses are never cached. */
@RestController
@RequestMapping("/api/v1/admin/categories")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Admin", description = "Moderation and administration (administrators only)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class AdminCategoryController {

    private static final CacheControl NO_STORE = CacheControl.noStore();

    private final AdminCategoryService categories;

    public AdminCategoryController(AdminCategoryService categories) {
        this.categories = categories;
    }

    @GetMapping
    @Operation(
            summary = "The category tree, hidden categories included",
            description = "Top-level categories in display order, each with its subcategories, and how many live listings each holds. "
                    + "The public tree (`GET /categories`) is cached by browsers for five minutes, so a change shows up for visitors within that time.")
    @ApiResponse(responseCode = "403", description = "The caller is not an administrator (FORBIDDEN)")
    public ResponseEntity<List<AdminCategoryResponse>> tree() {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(categories.tree());
    }

    @PostMapping
    @Operation(
            summary = "Add a category or a subcategory",
            description = "With `parentId` it is a subcategory of that top-level category. It starts visible and goes last among its siblings unless "
                    + "`sortOrder` says otherwise; its address is made from the name unless `slug` is given.")
    @ApiResponse(responseCode = "201", description = "Created")
    @ApiResponse(responseCode = "400", description = "Invalid input, an unknown or non-top-level parent, or an address already in use (VALIDATION_FAILED)")
    @ApiResponse(responseCode = "409", description = "A sibling already has this name (CONFLICT)")
    public ResponseEntity<AdminCategoryResponse> create(Authentication authentication, @Valid @RequestBody CategoryRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(NO_STORE).body(categories.create(actor(authentication), request));
    }

    @PutMapping("/{id}")
    @Operation(
            summary = "Edit a category",
            description = "Name, address, icon, description and position. A category never changes parent: its listings are filed under this one. "
                    + "A `slug` left out keeps the address; a `sortOrder` left out keeps the position.")
    @ApiResponse(responseCode = "400", description = "Invalid input, an attempt to move it, or an address already in use (VALIDATION_FAILED)")
    @ApiResponse(responseCode = "404", description = "No such category (NOT_FOUND)")
    @ApiResponse(responseCode = "409", description = "A sibling already has this name (CONFLICT)")
    public ResponseEntity<AdminCategoryResponse> update(
            Authentication authentication, @PathVariable Integer id, @Valid @RequestBody CategoryRequest request) {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(categories.update(actor(authentication), id, request));
    }

    @PatchMapping("/{id}/active")
    @Operation(
            summary = "Hide a category or show it again",
            description = "Categories are never deleted, because listings are filed under them. A hidden category disappears from the pickers and the "
                    + "public pages (and takes its subcategories with it); listings already in it keep it. Doing the same twice is harmless.")
    @ApiResponse(responseCode = "404", description = "No such category (NOT_FOUND)")
    @ApiResponse(responseCode = "422", description = "A subcategory cannot be shown while its top-level category is hidden (BUSINESS_RULE_VIOLATION)")
    public ResponseEntity<AdminCategoryResponse> setActive(
            Authentication authentication, @PathVariable Integer id, @Valid @RequestBody CategoryActiveRequest request) {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(categories.setActive(actor(authentication), id, request.active()));
    }

    private static UUID actor(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }
}
