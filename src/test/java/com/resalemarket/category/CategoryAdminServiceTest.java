package com.resalemarket.category;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.resalemarket.category.dto.AdminCategoryView;
import com.resalemarket.category.dto.CategoryRequest;
import com.resalemarket.category.dto.CategoryUpdate;
import com.resalemarket.category.entity.Category;
import com.resalemarket.common.exception.BusinessRuleException;
import com.resalemarket.common.exception.ConflictException;
import com.resalemarket.common.exception.FieldValidationException;
import com.resalemarket.common.exception.ResourceNotFoundException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/** The rules an administrator's category changes must keep, without a database. */
@ExtendWith(MockitoExtension.class)
class CategoryAdminServiceTest {

    @Mock
    private CategoryRepository repository;

    private CategoryService service;

    @BeforeEach
    void setUp() {
        service = new CategoryService(repository, new CategoryMapperImpl());
    }

    private static Category stored(int id, Integer parentId, String name, String slug, boolean active, int sortOrder) {
        Category category = Category.create(parentId, name, slug, "icon", "About " + name, sortOrder);
        ReflectionTestUtils.setField(category, "id", id);
        category.setActive(active);
        return category;
    }

    private static CategoryRequest request(Integer parentId, String name, String slug, Integer sortOrder) {
        return new CategoryRequest(parentId, name, slug, "gamepad", "Things to play with", sortOrder);
    }

    private void saveReturnsTheCategory() {
        when(repository.saveAndFlush(any(Category.class))).thenAnswer(call -> {
            Category saved = call.getArgument(0);
            if (saved.getId() == null) {
                ReflectionTestUtils.setField(saved, "id", 99);
            }
            return saved;
        });
    }

    // --- creating ------------------------------------------------------------------------------------------------------

    @Test
    void aTopLevelCategoryStartsVisibleAndGoesLastWithAnAddressMadeFromItsName() {
        when(repository.maxRootSortOrder()).thenReturn(140);
        saveReturnsTheCategory();

        AdminCategoryView created = service.create(request(null, "Toys & Games", null, null));

        ArgumentCaptor<Category> saved = ArgumentCaptor.forClass(Category.class);
        verify(repository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getParentId()).isNull();
        assertThat(saved.getValue().isActive()).isTrue();
        assertThat(created.slug()).isEqualTo("toys-games");
        assertThat(created.sortOrder()).isEqualTo(150);
        assertThat(created.name()).isEqualTo("Toys & Games");
        assertThat(created.icon()).isEqualTo("gamepad");
    }

    @Test
    void aTakenAddressGetsANumber() {
        when(repository.existsBySlug("toys")).thenReturn(true);
        when(repository.existsBySlug("toys-2")).thenReturn(false);
        saveReturnsTheCategory();

        assertThat(service.create(request(null, "Toys", null, 5)).slug()).isEqualTo("toys-2");
    }

    @Test
    void anAddressTheAdministratorChoosesMustBeFree() {
        when(repository.existsBySlug("mine")).thenReturn(true);

        assertThatThrownBy(() -> service.create(request(null, "Toys", "mine", null)))
                .isInstanceOfSatisfying(FieldValidationException.class, ex -> assertThat(ex.getViolations().get(0).field()).isEqualTo("slug"));

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void aSubcategoryNeedsAnExistingTopLevelParent() {
        when(repository.findById(7)).thenReturn(Optional.empty());
        when(repository.findById(8)).thenReturn(Optional.of(stored(8, 1, "Phones", "phones", true, 10)));

        assertThatThrownBy(() -> service.create(request(7, "Cases", null, null)))
                .isInstanceOfSatisfying(FieldValidationException.class, ex -> assertThat(ex.getViolations().get(0).field()).isEqualTo("parentId"));
        assertThatThrownBy(() -> service.create(request(8, "Cases", null, null)))
                .isInstanceOfSatisfying(FieldValidationException.class, ex -> assertThat(ex.getViolations().get(0).field()).isEqualTo("parentId"));

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void aSubcategoryGoesLastUnderItsParent() {
        when(repository.findById(1)).thenReturn(Optional.of(stored(1, null, "Mobiles", "mobiles", true, 10)));
        when(repository.maxSortOrderUnder(1)).thenReturn(30);
        saveReturnsTheCategory();

        AdminCategoryView created = service.create(request(1, "Cases", null, null));

        assertThat(created.parentId()).isEqualTo(1);
        assertThat(created.sortOrder()).isEqualTo(40);
    }

    @Test
    void aSiblingWithTheSameNameIsAConflictWhateverTheCase() {
        when(repository.existsByParentIdIsNullAndNameIgnoreCase("toys")).thenReturn(true);
        when(repository.findById(1)).thenReturn(Optional.of(stored(1, null, "Mobiles", "mobiles", true, 10)));
        when(repository.existsByParentIdAndNameIgnoreCase(1, "cases")).thenReturn(true);

        assertThatThrownBy(() -> service.create(request(null, "toys", null, null))).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.create(request(1, "cases", null, null))).isInstanceOf(ConflictException.class);

        verify(repository, never()).saveAndFlush(any());
    }

    // --- editing -------------------------------------------------------------------------------------------------------

    @Test
    void anEditReplacesTheEditableFieldsAndReportsBeforeAndAfter() {
        Category phones = stored(2, 1, "Phones", "phones", true, 20);
        when(repository.findWithLockById(2)).thenReturn(Optional.of(phones));

        CategoryUpdate update = service.update(2, new CategoryRequest(1, "Mobile phones", "mobile-phones-2", "phone", "New text", 25));

        assertThat(update.before().name()).isEqualTo("Phones");
        assertThat(update.before().slug()).isEqualTo("phones");
        assertThat(update.after().name()).isEqualTo("Mobile phones");
        assertThat(update.after().slug()).isEqualTo("mobile-phones-2");
        assertThat(update.after().icon()).isEqualTo("phone");
        assertThat(update.after().sortOrder()).isEqualTo(25);
        assertThat(update.after().parentId()).isEqualTo(1);
        verify(repository).saveAndFlush(phones);
    }

    @Test
    void anEditThatLeavesTheAddressAndPositionOutKeepsThem() {
        Category phones = stored(2, 1, "Phones", "phones", true, 20);
        when(repository.findWithLockById(2)).thenReturn(Optional.of(phones));

        CategoryUpdate update = service.update(2, request(null, "Phones", null, null));

        assertThat(update.after().slug()).isEqualTo("phones");
        assertThat(update.after().sortOrder()).isEqualTo(20);
    }

    @Test
    void aCategoryCannotBeMovedToAnotherParent() {
        when(repository.findWithLockById(2)).thenReturn(Optional.of(stored(2, 1, "Phones", "phones", true, 20)));

        assertThatThrownBy(() -> service.update(2, request(5, "Phones", null, null)))
                .isInstanceOfSatisfying(FieldValidationException.class, ex -> assertThat(ex.getViolations().get(0).field()).isEqualTo("parentId"));

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void renamingToANameAnotherSiblingHasIsAConflictButKeepingYourOwnNameIsNot() {
        when(repository.findWithLockById(2)).thenReturn(Optional.of(stored(2, 1, "Phones", "phones", true, 20)));
        when(repository.existsByParentIdAndNameIgnoreCaseAndIdNot(1, "Tablets", 2)).thenReturn(true);

        assertThatThrownBy(() -> service.update(2, request(1, "Tablets", null, null))).isInstanceOf(ConflictException.class);
        assertThat(service.update(2, request(null, "Phones", null, null)).after().name()).isEqualTo("Phones");
    }

    @Test
    void aTopLevelRenameIsComparedAmongTopLevelCategories() {
        when(repository.findWithLockById(1)).thenReturn(Optional.of(stored(1, null, "Mobiles", "mobiles", true, 10)));
        when(repository.existsByParentIdIsNullAndNameIgnoreCaseAndIdNot("Books", 1)).thenReturn(true);

        assertThatThrownBy(() -> service.update(1, request(null, "Books", null, null))).isInstanceOf(ConflictException.class);
    }

    @Test
    void anAddressUsedByAnotherCategoryIsRefusedOnEdit() {
        when(repository.findWithLockById(2)).thenReturn(Optional.of(stored(2, 1, "Phones", "phones", true, 20)));
        when(repository.existsBySlugAndIdNot("tablets", 2)).thenReturn(true);

        assertThatThrownBy(() -> service.update(2, request(null, "Phones", "tablets", null)))
                .isInstanceOfSatisfying(FieldValidationException.class, ex -> assertThat(ex.getViolations().get(0).field()).isEqualTo("slug"));
    }

    @Test
    void anUnknownCategoryIsNotFound() {
        when(repository.findWithLockById(404)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(404, request(null, "x1", null, null))).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.setActive(404, false)).isInstanceOf(ResourceNotFoundException.class);
    }

    // --- hiding and showing --------------------------------------------------------------------------------------------

    @Test
    void aCategoryCanBeHiddenAndShownAgain() {
        Category books = stored(4, null, "Books", "books", true, 40);
        when(repository.findWithLockById(4)).thenReturn(Optional.of(books));

        assertThat(service.setActive(4, false).active()).isFalse();
        assertThat(service.setActive(4, true).active()).isTrue();
    }

    @Test
    void aSubcategoryCannotBeShownWhileItsParentIsHidden() {
        Category hiddenSub = stored(2, 1, "Phones", "phones", false, 20);
        when(repository.findWithLockById(2)).thenReturn(Optional.of(hiddenSub));
        when(repository.findById(1)).thenReturn(Optional.of(stored(1, null, "Mobiles", "mobiles", false, 10)));

        assertThatThrownBy(() -> service.setActive(2, true)).isInstanceOf(BusinessRuleException.class);

        assertThat(hiddenSub.isActive()).isFalse();
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void aSubcategoryCanBeShownWhenItsParentIsVisibleAndHiddenWhateverTheParent() {
        Category sub = stored(2, 1, "Phones", "phones", false, 20);
        when(repository.findWithLockById(2)).thenReturn(Optional.of(sub));
        when(repository.findById(1)).thenReturn(Optional.of(stored(1, null, "Mobiles", "mobiles", true, 10)));

        assertThat(service.setActive(2, true).active()).isTrue();
        assertThat(service.setActive(2, false).active()).isFalse();
    }

    // --- the administrator's list --------------------------------------------------------------------------------------

    @Test
    void theAdministratorsListHasEveryCategoryInOrderHiddenOnesIncluded() {
        when(repository.findAllByOrderBySortOrderAscIdAsc()).thenReturn(List.of(
                stored(1, null, "Mobiles", "mobiles", true, 10), stored(2, 1, "Old phones", "old-phones", false, 20)));

        assertThat(service.adminList()).extracting(AdminCategoryView::name).containsExactly("Mobiles", "Old phones");
        assertThat(service.adminList()).extracting(AdminCategoryView::active).containsExactly(true, false);
    }
}
