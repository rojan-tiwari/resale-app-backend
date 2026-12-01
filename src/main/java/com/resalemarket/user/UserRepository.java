package com.resalemarket.user;

import com.resalemarket.user.entity.User;
import com.resalemarket.user.entity.UserStatus;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import java.util.Collection;
import java.util.List;

public interface UserRepository extends JpaRepository<User, UUID> {

    /** {@code email} must already be normalised ({@link User#normaliseEmail}). */
    boolean existsByEmail(String email);

    /** Loads the roles in the same query: the authorities are read after the lookup, outside any lazy-loading session. */
    @EntityGraph(attributePaths = "roles")
    Optional<User> findByEmail(String email);

    @EntityGraph(attributePaths = "roles")
    Optional<User> findWithRolesById(UUID id);

    /**
     * The account locked for update, so wrong-password counts and lock-outs of one account are applied one after the other
     * even when several sign-in attempts arrive at once. The roles are deliberately not fetched: PostgreSQL cannot lock
     * the nullable side of the outer join an entity graph would add.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<User> findWithLockByEmail(String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<User> findWithLockById(UUID id);

    /** Whether the account is active and holds the role, read fresh from the database (an access token may be up to 15 minutes old). */
    @Query("select count(u) > 0 from User u join u.roles r where u.id = :id and r.name = :roleName and u.status = com.resalemarket.user.entity.UserStatus.ACTIVE")
    boolean existsActiveWithRole(UUID id, String roleName);

    /**
     * Ids of the accounts with one of these statuses. An {@code IN} list (not {@code <> 'ACTIVE'}) so that
     * {@code idx_users_status_created} is used: almost every account is active, and a "not equal" would scan them all.
     */
    @Query("select u.id from User u where u.status in :statuses")
    List<UUID> findIdsByStatusIn(Collection<UserStatus> statuses);
}
