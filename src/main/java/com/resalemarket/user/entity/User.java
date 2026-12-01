package com.resalemarket.user.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

/**
 * The login identity: e-mail, password hash, status and roles. Personal details live in {@link UserProfile}.
 * This entity never leaves the {@code user} module; controllers return DTOs, so the hash cannot leak.
 */
@Entity
@Table(name = "users")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    /** Always stored lower-case (see {@link #normaliseEmail}); the database enforces this with a CHECK constraint. */
    @Column(nullable = false, length = 254)
    private String email;

    /** Delegating-encoder format, e.g. {@code {bcrypt}$2a$10$...}. Never returned by the API. */
    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private UserStatus status = UserStatus.ACTIVE;

    /** Wrong passwords since the last successful sign-in or lock-out; reset to 0 when the account gets locked. */
    /** When an administrator suspended the account, and why (shown to administrators only); both are cleared on reactivation. */
    @Column(name = "suspended_at")
    private Instant suspendedAt;

    @Column(name = "suspension_reason", length = 500)
    private String suspensionReason;

    @Column(name = "failed_login_attempts", nullable = false)
    private int failedLoginAttempts;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    /** When the person agreed to the terms on the sign-up form, and which version; both empty if they did not (see V16). */
    @Column(name = "terms_accepted_at")
    private Instant termsAcceptedAt;

    @Column(name = "terms_version", length = 20)
    private String termsVersion;

    /** Set by the database ({@code DEFAULT now()}) and read back after the insert. */
    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    /** Maintained by the {@code trg_users_updated_at} trigger, never by application code. */
    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Column(name = "updated_at", nullable = false, insertable = false, updatable = false)
    private Instant updatedAt;

    /** Optimistic locking; {@code null} until the first save so Spring Data treats the entity as new. */
    @Version
    private Long version;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "user_roles",
            joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "role_id"))
    private Set<Role> roles = new HashSet<>();

    /** A new, active account holding the given roles. */
    public static User register(String email, String passwordHash, Role... roles) {
        User user = new User();
        user.email = normaliseEmail(email);
        user.passwordHash = passwordHash;
        user.roles.addAll(java.util.Arrays.asList(roles));
        return user;
    }

    public void acceptTerms(Instant now, String version) {
        termsAcceptedAt = now;
        termsVersion = version;
    }

    /**
     * The account is closed at its owner's request: it can never sign in again, and what identifies the person is replaced. The e-mail address
     * becomes a unique placeholder (so the real address can be used for a new account) and the password hash one that nobody knows.
     */
    public void close(String anonymisedEmail, String unusableHash) {
        status = UserStatus.DELETED;
        email = anonymisedEmail;
        passwordHash = unusableHash;
        failedLoginAttempts = 0;
        lockedUntil = null;
        suspendedAt = null;
        suspensionReason = null;
        termsAcceptedAt = null;
        termsVersion = null;
    }

    /** The one canonical spelling of an e-mail address: trimmed and lower-case, so lookups are case-insensitive. */
    public static String normaliseEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    public boolean isLockedAt(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }

    /**
     * Counts a wrong password and locks the account for {@code lockout} once {@code maxAttempts} wrong passwords have been
     * entered in a row. The counter starts again at 0 after a lock, and attempts made while the account is locked (or
     * suspended) are not counted, so someone hammering a locked account cannot keep extending the lock.
     *
     * @return {@code true} if this attempt locked the account
     */
    public boolean registerFailedLogin(Instant now, int maxAttempts, Duration lockout) {
        if (status != UserStatus.ACTIVE || isLockedAt(now)) {
            return false;
        }
        failedLoginAttempts++;
        if (failedLoginAttempts < maxAttempts) {
            return false;
        }
        lockedUntil = now.plus(lockout);
        failedLoginAttempts = 0;
        return true;
    }

    public boolean hasRole(String roleName) {
        return roles.stream().anyMatch(role -> role.getName().equals(roleName));
    }

    /** Adds a role. The caller has checked who may be given it. */
    public void grantRole(Role role) {
        roles.add(role);
    }

    /** Takes a role away. The caller has checked who may lose it. */
    public void revokeRole(String roleName) {
        roles.removeIf(role -> role.getName().equals(roleName));
    }

    /** An administrator suspends the account. The caller has checked who may be suspended and that it is active. */
    public void suspend(Instant now, String reason) {
        status = UserStatus.SUSPENDED;
        suspendedAt = now;
        suspensionReason = reason;
    }

    /** An administrator lifts a suspension. The wrong-password count and any lock-out start afresh. */
    public void reactivate() {
        status = UserStatus.ACTIVE;
        suspendedAt = null;
        suspensionReason = null;
        failedLoginAttempts = 0;
        lockedUntil = null;
    }

    /** A correct password: forgets earlier wrong ones and any expired lock, and remembers when. */
    public void registerSuccessfulLogin(Instant now) {
        failedLoginAttempts = 0;
        lockedUntil = null;
        lastLoginAt = now;
    }

    /**
     * Replaces the password hash. Whoever can do this has proved they own the account (they knew the old password or
     * held a reset link), so an existing lock-out and the wrong-password counter are cleared too.
     */
    public void replacePasswordHash(String newPasswordHash) {
        passwordHash = newPasswordHash;
        failedLoginAttempts = 0;
        lockedUntil = null;
    }
}
