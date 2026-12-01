package com.resalemarket.auth.twostep;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface UserTotpRepository extends JpaRepository<UserTotp, UUID> {

    @Query("select count(t) > 0 from UserTotp t where t.userId = :userId and t.confirmedAt is not null")
    boolean existsConfirmed(UUID userId);

    @Query("select t.userId from UserTotp t where t.userId in :userIds and t.confirmedAt is not null")
    List<UUID> findConfirmedAmong(Collection<UUID> userIds);

    /**
     * Records that the code of this time step was used, but only if no later (or the same) step was used before. Exactly one of two requests that
     * present the same code at the same moment gets {@code 1}; the other gets {@code 0} and is refused, so a code works once.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update UserTotp t set t.lastUsedStep = :step where t.userId = :userId and t.confirmedAt is not null and t.lastUsedStep < :step")
    int advanceStep(UUID userId, long step);
}
