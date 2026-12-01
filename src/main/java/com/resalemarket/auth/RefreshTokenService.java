package com.resalemarket.auth;

import com.resalemarket.auth.entity.RefreshToken;
import com.resalemarket.auth.entity.RevocationReason;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Issues, rotates and revokes refresh tokens (see ARCHITECTURE.md, section 6).
 *
 * <ul>
 *   <li>A token is 256 random bits; the database only ever holds its SHA-256 hash.</li>
 *   <li>Using a token <b>rotates</b> it: the old one is revoked and a new one with the same family takes its place.</li>
 *   <li>Presenting a token that was already rotated means two parties hold the same session, so the whole family is
 *       revoked and both are signed out ({@link RevocationReason#REUSE_DETECTED}).</li>
 * </ul>
 *
 * <p>One exception keeps ordinary use working: a token rotated only moments ago (see
 * {@link AuthProperties#refreshReuseGrace()}) is a race between two tabs of the same browser, which share one cookie
 * jar. The tab that lost the race gets a fresh access token but no new refresh token; the winning response has already
 * stored the new cookie.
 */
@Service
public class RefreshTokenService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);

    private final RefreshTokenRepository repository;
    private final AuthProperties properties;
    private final SessionProperties session;
    private final Clock clock;

    public RefreshTokenService(RefreshTokenRepository repository, AuthProperties properties, SessionProperties session, Clock clock) {
        this.session = session;
        this.repository = repository;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * The result of a successful rotation.
     *
     * @param userId the account the session belongs to
     * @param token  the replacement refresh token, or {@code null} when the request lost a race with another tab (the
     *               cookie must then be left alone)
     */
    public record Rotation(UUID userId, String token) {

        /** Keeps the token out of logs. */
        @Override
        public String toString() {
            return "Rotation[userId=" + userId + "]";
        }
    }

    /** Starts a new session (a new token family) for a login and returns the token to hand to the browser. */
    @Transactional
    public String start(UUID userId, ClientInfo client) {
        Instant now = clock.instant();
        return save(userId, UUID.randomUUID(), now, client, now).rawToken();
    }

    /**
     * Exchanges a refresh token for a new one.
     *
     * @return the rotation, or empty when the token is unknown, expired, revoked or was reused; the caller answers 401
     *     in every one of those cases and does not say which it was
     */
    @Transactional
    public Optional<Rotation> rotate(String rawToken, ClientInfo client) {
        Instant now = clock.instant();
        Optional<RefreshToken> found = repository.findByTokenHash(hash(rawToken));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        RefreshToken current = found.get();

        if (current.isRevoked()) {
            return current.getRevokedReason() == RevocationReason.ROTATED ? reused(current, now) : Optional.empty();
        }
        if (current.isExpiredAt(now)) {
            return Optional.empty();
        }

        Saved successor = save(current.getUserId(), current.getFamilyId(), current.getFamilyStartedAt(), client, now);
        current.rotate(now, successor.token().getId());
        return Optional.of(new Rotation(current.getUserId(), successor.rawToken()));
    }

    /** Ends the session this token belongs to (sign out). Unknown or already revoked tokens are ignored. */
    @Transactional
    public void revoke(String rawToken) {
        repository.findByTokenHash(hash(rawToken)).ifPresent(token ->
                repository.revokeActiveInFamily(token.getFamilyId(), clock.instant(), RevocationReason.LOGOUT));
    }

    /**
     * Ends every session of a person (sign out of all devices). Tokens that were already revoked keep their original
     * reason, so the history of how each session ended is not rewritten.
     *
     * @return how many sessions were still open
     */
    @Transactional
    public int revokeAll(UUID userId) {
        return revokeAll(userId, RevocationReason.LOGOUT);
    }

    /** Like {@link #revokeAll(UUID)}, recording why (for example {@link RevocationReason#PASSWORD_CHANGED}). */
    @Transactional
    public int revokeAll(UUID userId, RevocationReason reason) {
        return repository.revokeActiveForUser(userId, clock.instant(), reason);
    }

    /** Erases the sessions of a person for good, with the address and browser each one remembers (when an account is deleted). */
    @Transactional
    public int deleteAll(UUID userId) {
        return repository.deleteAllForUser(userId);
    }

    /** Housekeeping: deletes the tokens that expired before {@code before} (the sessions they belonged to ended on their own). */
    @Transactional
    public int deleteExpiredBefore(Instant before) {
        return repository.deleteExpiredBefore(before);
    }

    /** A token that was already rotated came back: a harmless race if it is fresh, theft if it is not. */
    private Optional<Rotation> reused(RefreshToken rotated, Instant now) {
        boolean sessionStillOpen = repository.existsByFamilyIdAndRevokedAtIsNull(rotated.getFamilyId());
        boolean withinGrace = now.isBefore(rotated.getRevokedAt().plus(properties.refreshReuseGrace()));
        if (sessionStillOpen && withinGrace) {
            return Optional.of(new Rotation(rotated.getUserId(), null));
        }
        if (sessionStillOpen) {
            int revoked = repository.revokeActiveInFamily(rotated.getFamilyId(), now, RevocationReason.REUSE_DETECTED);
            log.warn("Refresh token reuse detected for user {}: revoked {} active token(s) of session {}",
                    rotated.getUserId(), revoked, rotated.getFamilyId());
        }
        return Optional.empty();
    }

    /**
     * A token lasts {@code refresh-token-ttl} from now, but never beyond the absolute end of its session (the sign-in plus {@code session.max-age}).
     * A rotation only happens while the current token is unexpired, and every token of the session is capped the same way, so the cap is always
     * still ahead of {@code now} here and the new token is valid for a moment at least.
     */
    private Saved save(UUID userId, UUID familyId, Instant familyStartedAt, ClientInfo client, Instant now) {
        String rawToken = newRawToken();
        Instant sliding = now.plus(properties.refreshTokenTtl());
        Instant absolute = familyStartedAt.plus(session.maxAge());
        RefreshToken token = repository.saveAndFlush(RefreshToken.issue(
                userId,
                familyId,
                familyStartedAt,
                hash(rawToken),
                now,
                sliding.isBefore(absolute) ? sliding : absolute,
                client.ipAddress(),
                client.userAgent()));
        return new Saved(token, rawToken);
    }

    private String newRawToken() {
        return OpaqueTokens.newToken();
    }

    /** SHA-256 as lower-case hex: 64 characters, the width of {@code refresh_tokens.token_hash}. */
    static String hash(String rawToken) {
        return OpaqueTokens.sha256Hex(rawToken);
    }

    private record Saved(RefreshToken token, String rawToken) {
    }
}
