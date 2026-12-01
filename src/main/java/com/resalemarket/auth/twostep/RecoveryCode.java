package com.resalemarket.auth.twostep;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.generator.EventType;
import org.hibernate.type.SqlTypes;

/** One single-use recovery code, kept only as a keyed hash. */
@Entity
@Table(name = "user_recovery_codes")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class RecoveryCode {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    /** Lower-case hex of the keyed hash: a fixed-width CHAR(64) column. */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "code_hash", nullable = false, length = 64)
    private String codeHash;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "used_at")
    private Instant usedAt;

    static RecoveryCode of(UUID userId, String codeHash) {
        RecoveryCode code = new RecoveryCode();
        code.userId = userId;
        code.codeHash = codeHash;
        return code;
    }
}
