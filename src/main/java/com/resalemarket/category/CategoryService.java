package com.resalemarket.category;

import com.resalemarket.category.dto.AdminCategoryView;
import com.resalemarket.category.dto.CategoryRequest;
import com.resalemarket.category.dto.CategoryResponse;
import com.resalemarket.category.dto.CategorySummary;
import com.resalemarket.category.dto.CategoryUpdate;
import com.resalemarket.category.entity.Category;
import com.resalemarket.common.exception.BusinessRuleException;
import com.resalemarket.common.exception.ConflictException;
import com.resalemarket.common.exception.FieldValidationException;
import com.resalemarket.common.exception.ResourceNotFoundException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The two-level category tree: what the public may browse, and what a listing may be filed under. */
@Service
@Transactional(readOnly = true)
public class CategoryService {

    private final CategoryRepository repository;
    private final CategoryMapper mapper;

    public CategoryService(CategoryRepository repository, CategoryMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    /** The active root categories, each with its active subcategories, in display order. */
    public List<CategoryResponse> getTree() {
        List<Category> active = repository.findByActiveTrueOrderBySortOrderAscIdAsc();
        Map<Integer, List<Category>> childrenByParent = active.stream()
                .filter(category -> !category.isRoot())
                .collect(Collectors.groupingBy(Category::getParentId, LinkedHashMap::new, Collectors.toList()));
        return active.stream()
                .filter(Category::isRoot)
                .map(root -> toNode(root, childrenByParent.getOrDefault(root.getId(), List.of())))
                .toList();
    }

    /**
     * One active category with its active subcategories.
     *
     * @throws ResourceNotFoundException if there is no such category, it is inactive, or its parent is
     */
    public CategoryResponse getCategory(Integer id) {
        Category category = repository.findById(id)
                .filter(Category::isActive)
                .orElseThrow(() -> new ResourceNotFoundException("Category", id));
        if (category.isRoot()) {
            List<Category> children = repository.findByActiveTrueOrderBySortOrderAscIdAsc().stream()
                    .filter(candidate -> id.equals(candidate.getParentId()))
                    .toList();
            return toNode(category, children);
        }
        boolean parentActive = repository.findById(category.getParentId()).filter(Category::isActive).isPresent();
        if (!parentActive) {
            throw new ResourceNotFoundException("Category", id);
        }
        return toNode(category, List.of());
    }

    /**
     * Checks that a listing may be filed under this category and subcategory: both active, the subcategory a child of the
     * category, and a subcategory chosen whenever the category has any. The database enforces the parent-child link with a
     * composite foreign key; this check answers with a message the seller can act on.
     *
     * @throws FieldValidationException naming {@code categoryId} or {@code subcategoryId}
     */
    public void requireSelectable(Integer categoryId, Integer subcategoryId) {
        Category category = repository.findById(categoryId)
                .filter(found -> found.isActive() && found.isRoot())
                .orElseThrow(() -> new FieldValidationException("categoryId", "Choose one of the listed categories."));

        if (subcategoryId == null) {
            boolean hasSubcategories = repository.findByActiveTrueOrderBySortOrderAscIdAsc().stream()
                    .anyMatch(candidate -> category.getId().equals(candidate.getParentId()));
            if (hasSubcategories) {
                throw new FieldValidationException("subcategoryId", "Choose a subcategory.");
            }
            return;
        }
        repository.findById(subcategoryId)
                .filter(found -> found.isActive() && category.getId().equals(found.getParentId()))
                .orElseThrow(() -> new FieldValidationException(
                        "subcategoryId", "This subcategory is not in the chosen category."));
    }

    /**
     * Names for the given ids, <b>including inactive categories</b>: a listing keeps showing the category it was filed under even
     * after that category is hidden from the pickers. Ids that do not exist are left out. One query for any number of listings.
     */
    public Map<Integer, CategorySummary> summaries(Collection<Integer> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return repository.findAllById(ids).stream()
                .collect(Collectors.toMap(Category::getId, mapper::toSummary, (first, second) -> first));
    }

    // ------------------------------------------------------------------------------------------ for administrators

    /** Every category, hidden ones included, in display order (roots and children together; the caller nests them). */
    public List<AdminCategoryView> adminList() {
        return repository.findAllByOrderBySortOrderAscIdAsc().stream().map(mapper::toAdminView).toList();
    }

    /**
     * Adds a category (or a subcategory when {@code parentId} is given). It starts active and goes last among its siblings unless a
     * position is given.
     *
     * @throws FieldValidationException if the parent does not exist or is itself a subcategory, or the address is taken
     * @throws ConflictException        if a sibling already has this name (compared without regard to case)
     */
    @Transactional
    public AdminCategoryView create(CategoryRequest request) {
        Integer parentId = request.parentId();
        if (parentId != null) {
            Category parent = repository.findById(parentId)
                    .orElseThrow(() -> new FieldValidationException("parentId", "Choose one of the existing categories."));
            if (!parent.isRoot()) {
                throw new FieldValidationException("parentId", "Subcategories can only be added to a top-level category.");
            }
        }
        requireFreeName(parentId, request.name(), null);
        String slug = request.slug() != null ? requireFreeSlug(request.slug(), null) : CategorySlugs.unique(request.name(), repository::existsBySlug);
        int sortOrder = request.sortOrder() != null
                ? request.sortOrder()
                : (parentId == null ? repository.maxRootSortOrder() : repository.maxSortOrderUnder(parentId)) + 10;
        Category saved = repository.saveAndFlush(Category.create(parentId, request.name(), slug, request.icon(), request.description(), sortOrder));
        return mapper.toAdminView(saved);
    }

    /**
     * Edits a category's name, address, icon, description and position. Where it sits in the tree never changes.
     *
     * @throws ResourceNotFoundException if there is no such category
     * @throws FieldValidationException  if it is asked to move to another parent, or the address is taken
     * @throws ConflictException         if a sibling already has this name
     */
    @Transactional
    public CategoryUpdate update(Integer id, CategoryRequest request) {
        Category category = repository.findWithLockById(id).orElseThrow(() -> new ResourceNotFoundException("Category", id));
        if (request.parentId() != null && !request.parentId().equals(category.getParentId())) {
            throw new FieldValidationException("parentId", "A category cannot be moved to another parent: its listings are filed under this one.");
        }
        AdminCategoryView before = mapper.toAdminView(category);
        requireFreeName(category.getParentId(), request.name(), id);
        String slug = request.slug() != null ? requireFreeSlug(request.slug(), id) : category.getSlug();
        category.edit(request.name(), slug, request.icon(), request.description(), request.sortOrder() != null ? request.sortOrder() : category.getSortOrder());
        repository.saveAndFlush(category);
        return new CategoryUpdate(before, mapper.toAdminView(category));
    }

    /**
     * Hides a category from the pickers and the public pages, or shows it again. Listings already filed under it keep it, and nothing
     * is cascaded: hiding a top-level category hides its subcategories with it (they are only reached through it), and showing it again
     * brings back the ones that were visible before.
     *
     * @throws ResourceNotFoundException if there is no such category
     * @throws BusinessRuleException     if a subcategory is to be shown while its top-level category is hidden
     */
    @Transactional
    public AdminCategoryView setActive(Integer id, boolean active) {
        Category category = repository.findWithLockById(id).orElseThrow(() -> new ResourceNotFoundException("Category", id));
        if (active && !category.isRoot() && !repository.findById(category.getParentId()).map(Category::isActive).orElse(false)) {
            throw new BusinessRuleException("Show the top-level category first: its subcategories are only reached through it.");
        }
        category.setActive(active);
        repository.saveAndFlush(category);
        return mapper.toAdminView(category);
    }

    private void requireFreeName(Integer parentId, String name, Integer ownId) {
        boolean taken;
        if (parentId == null) {
            taken = ownId == null ? repository.existsByParentIdIsNullAndNameIgnoreCase(name) : repository.existsByParentIdIsNullAndNameIgnoreCaseAndIdNot(name, ownId);
        } else {
            taken = ownId == null ? repository.existsByParentIdAndNameIgnoreCase(parentId, name) : repository.existsByParentIdAndNameIgnoreCaseAndIdNot(parentId, name, ownId);
        }
        if (taken) {
            throw new ConflictException("A category with this name already exists here.");
        }
    }

    private String requireFreeSlug(String slug, Integer ownId) {
        boolean taken = ownId == null ? repository.existsBySlug(slug) : repository.existsBySlugAndIdNot(slug, ownId);
        if (taken) {
            throw new FieldValidationException("slug", "This address is already used by another category.");
        }
        return slug;
    }

    private CategoryResponse toNode(Category category, List<Category> children) {
        return mapper.toResponse(category, children.stream().map(child -> toNode(child, List.of())).toList());
    }
}
