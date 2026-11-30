package com.resalemarket.admin;

import com.resalemarket.admin.dto.AdminCategoryResponse;
import com.resalemarket.audit.AuditAction;
import com.resalemarket.audit.AuditLogService;
import com.resalemarket.audit.AuditTarget;
import com.resalemarket.category.CategoryService;
import com.resalemarket.category.dto.AdminCategoryView;
import com.resalemarket.category.dto.CategoryRequest;
import com.resalemarket.category.dto.CategoryUpdate;
import com.resalemarket.listing.ListingService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Category management for administrators. The rules (two levels, unique names and addresses, a category never moves) belong to the
 * {@code category} module; this service adds how many live listings each category holds, and the audit record, in the same transaction.
 */
@Service
@Transactional(readOnly = true)
public class AdminCategoryService {

    private final CategoryService categoryService;
    private final ListingService listingService;
    private final AuditLogService auditLog;

    public AdminCategoryService(CategoryService categoryService, ListingService listingService, AuditLogService auditLog) {
        this.categoryService = categoryService;
        this.listingService = listingService;
        this.auditLog = auditLog;
    }

    /** The whole tree, hidden categories included: top-level categories in display order, each with its subcategories. */
    public List<AdminCategoryResponse> tree() {
        List<AdminCategoryView> all = categoryService.adminList();
        Map<Integer, Long> counts = listingService.liveCountsByCategory();
        return all.stream()
                .filter(category -> category.parentId() == null)
                .map(root -> node(root, counts, all.stream().filter(child -> root.id().equals(child.parentId())).toList()))
                .toList();
    }

    @Transactional
    public AdminCategoryResponse create(UUID actorId, CategoryRequest request) {
        AdminCategoryView created = categoryService.create(request);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("name", created.name());
        details.put("slug", created.slug());
        details.put("parentId", created.parentId());
        auditLog.record(actorId, AuditAction.CATEGORY_CREATED, AuditTarget.CATEGORY, created.id(), details);
        return node(created, listingService.liveCountsByCategory(), List.of());
    }

    @Transactional
    public AdminCategoryResponse update(UUID actorId, Integer id, CategoryRequest request) {
        CategoryUpdate update = categoryService.update(id, request);
        Map<String, Object> changes = changes(update.before(), update.after());
        if (!changes.isEmpty()) {
            auditLog.record(actorId, AuditAction.CATEGORY_UPDATED, AuditTarget.CATEGORY, id, changes);
        }
        return node(update.after(), listingService.liveCountsByCategory(), List.of());
    }

    @Transactional
    public AdminCategoryResponse setActive(UUID actorId, Integer id, boolean active) {
        AdminCategoryView before = categoryService.adminList().stream().filter(category -> category.id().equals(id)).findFirst().orElse(null);
        AdminCategoryView after = categoryService.setActive(id, active);
        Map<Integer, Long> counts = listingService.liveCountsByCategory();
        if (before != null && before.active() != after.active()) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("name", after.name());
            details.put("liveListings", counts.getOrDefault(id, 0L));
            auditLog.record(actorId, active ? AuditAction.CATEGORY_ACTIVATED : AuditAction.CATEGORY_DEACTIVATED, AuditTarget.CATEGORY, id, details);
        }
        return node(after, counts, List.of());
    }

    private static AdminCategoryResponse node(AdminCategoryView category, Map<Integer, Long> counts, List<AdminCategoryView> children) {
        List<AdminCategoryResponse> nested = new ArrayList<>();
        for (AdminCategoryView child : children) {
            nested.add(node(child, counts, List.of()));
        }
        return AdminCategoryResponse.of(category, counts.getOrDefault(category.id(), 0L), nested);
    }

    /** The fields that changed, each as {@code {from, to}}; nothing when the edit changed nothing. */
    private static Map<String, Object> changes(AdminCategoryView before, AdminCategoryView after) {
        Map<String, Object> changes = new LinkedHashMap<>();
        change(changes, "name", before.name(), after.name());
        change(changes, "slug", before.slug(), after.slug());
        change(changes, "icon", before.icon(), after.icon());
        change(changes, "description", before.description(), after.description());
        change(changes, "sortOrder", before.sortOrder(), after.sortOrder());
        return changes;
    }

    private static void change(Map<String, Object> changes, String field, Object from, Object to) {
        if (!Objects.equals(from, to)) {
            Map<String, Object> pair = new LinkedHashMap<>();
            pair.put("from", from);
            pair.put("to", to);
            changes.put(field, pair);
        }
    }
}
