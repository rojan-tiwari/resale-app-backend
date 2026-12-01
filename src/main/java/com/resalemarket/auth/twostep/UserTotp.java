package com.resalemarket.auth.twostep;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

/** An account's authenticator secret (encrypted) and where it stands: pending until the first code has been entered, then in force. */
@Entity
@Table(name = "user_totp")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class UserTotp {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "secret_encrypted", nullable = false, length = 255)
    private String secretEncrypted;

    /** {@code null} while the setup is not finished: such a row protects nothing and is replaced by the next setup. */
    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "last_used_step", nullable = false)
    private long lastUsedStep;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    static UserTotp pending(UUID userId, String secretEncrypted) {
        UserTotp totp = new UserTotp();
        totp.userId = userId;
        totp.secretEncrypted = secretEncrypted;
        return totp;
    }

    /** A setup that was started again before it was finished: a new secret, and the old one is gone. */
    void replaceSecret(String secretEncrypted) {
        this.secretEncrypted = secretEncrypted;
    }

    boolean isConfirmed() {
        return confirmedAt != null;
    }

    void confirm(Instant now, long step) {
        confirmedAt = now;
        lastUsedStep = step;
    }
}
