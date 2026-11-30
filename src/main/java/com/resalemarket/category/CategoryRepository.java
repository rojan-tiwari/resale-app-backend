package com.resalemarket.category;

import com.resalemarket.category.entity.Category;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CategoryRepository extends JpaRepository<Category, Integer> {

    /** Every active category, roots and children together: the whole tree is about a hundred rows. */
    List<Category> findByActiveTrueOrderBySortOrderAscIdAsc();

    /** Every category, hidden ones too, for the administrator's screen. */
    List<Category> findAllByOrderBySortOrderAscIdAsc();

    /** Locked until the end of the transaction, so two administrators editing one category are handled one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Category> findWithLockById(Integer id);

    boolean existsBySlug(String slug);

    boolean existsBySlugAndIdNot(String slug, Integer id);

    /** Names are compared without regard to case, so "Phones" and "phones" cannot both exist under one parent. */
    boolean existsByParentIdAndNameIgnoreCase(Integer parentId, String name);

    boolean existsByParentIdIsNullAndNameIgnoreCase(String name);

    boolean existsByParentIdAndNameIgnoreCaseAndIdNot(Integer parentId, String name, Integer id);

    boolean existsByParentIdIsNullAndNameIgnoreCaseAndIdNot(String name, Integer id);

    boolean existsByParentId(Integer parentId);

    @Query("select coalesce(max(c.sortOrder), 0) from Category c where c.parentId is null")
    int maxRootSortOrder();

    @Query("select coalesce(max(c.sortOrder), 0) from Category c where c.parentId = :parentId")
    int maxSortOrderUnder(@Param("parentId") Integer parentId);
}
