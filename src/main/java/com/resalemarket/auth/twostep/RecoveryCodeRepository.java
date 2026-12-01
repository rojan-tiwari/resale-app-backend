package com.resalemarket.auth.twostep;

import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface RecoveryCodeRepository extends JpaRepository<RecoveryCode, UUID> {

    long countByUserIdAndUsedAtIsNull(UUID userId);

    /** Marks the code used if it exists, belongs to this account and is unused: {@code 1} for exactly one of any number of simultaneous tries. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update RecoveryCode c set c.usedAt = :now where c.userId = :userId and c.codeHash = :hash and c.usedAt is null")
    int consume(UUID userId, String hash, Instant now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from RecoveryCode c where c.userId = :userId")
    void deleteAllFor(UUID userId);
}
