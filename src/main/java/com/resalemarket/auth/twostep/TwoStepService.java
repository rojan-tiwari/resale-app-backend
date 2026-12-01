package com.resalemarket.auth.twostep;

import com.resalemarket.common.exception.BusinessRuleException;
import com.resalemarket.common.exception.ConflictException;
import com.resalemarket.common.exception.FieldValidationException;
import com.resalemarket.common.exception.ForbiddenException;
import com.resalemarket.user.UserService;
import com.resalemarket.user.dto.UserResponse;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Two-step sign-in with an authenticator app: setting it up, turning it off, the recovery codes, and checking a code at sign-in.
 *
 * <p>Setting up is two calls, so a mistyped key never locks anybody out: {@link #beginSetup} makes a secret that protects nothing yet, and only
 * {@link #confirm} (a correct code from the app) puts it in force. Every change of the settings needs the account's password <em>and</em> a
 * current code (or recovery code), so a stolen access token cannot turn the protection off.
 */
@Service
public class TwoStepService {

    public static final String CODE_REFUSED = "That code is not right. Check the time on your phone and try again.";
    static final int RECOVERY_CODE_LENGTH = 10;

    private static final Logger log = LoggerFactory.getLogger(TwoStepService.class);
    private static final int SECRET_BYTES = 20;

    private final SecureRandom random = new SecureRandom();
    private final UserTotpRepository totps;
    private final RecoveryCodeRepository recoveryCodes;
    private final SecretVault vault;
    private final TwoStepProperties properties;
    private final TwoStepRateLimits limits;
    private final UserService userService;
    private final AuthenticationManager authenticationManager;
    private final Clock clock;

    public TwoStepService(
            UserTotpRepository totps,
            RecoveryCodeRepository recoveryCodes,
            SecretVault vault,
            TwoStepProperties properties,
            TwoStepRateLimits limits,
            UserService userService,
            AuthenticationManager authenticationManager,
            Clock clock) {
        this.totps = totps;
        this.recoveryCodes = recoveryCodes;
        this.vault = vault;
        this.properties = properties;
        this.limits = limits;
        this.userService = userService;
        this.authenticationManager = authenticationManager;
        this.clock = clock;
    }

    /**
     * @param enabled           two-step sign-in is in force
     * @param recoveryCodesLeft unused recovery codes
     * @param required          the account is an administrator and the operator requires two-step for them
     */
    public record Status(boolean enabled, int recoveryCodesLeft, boolean required) {
    }

    /** What the setup screen shows once: the key to type into the app, and the same as a link for apps on the same phone. */
    public record Setup(String secret, String otpauthUri) {

        /** Keeps the secret out of logs. */
        @Override
        public String toString() {
            return "Setup[]";
        }
    }

    @Transactional(readOnly = true)
    public Status status(UUID userId) {
        boolean enabled = totps.existsConfirmed(userId);
        boolean required = properties.requireForAdmins() && userService.isAdministrator(userId);
        return new Status(enabled, enabled ? (int) recoveryCodes.countByUserIdAndUsedAtIsNull(userId) : 0, required);
    }

    /** Whether sign-in for this account needs a code. */
    @Transactional(readOnly = true)
    public boolean isEnabled(UUID userId) {
        return totps.existsConfirmed(userId);
    }

    /** Which of these accounts have two-step sign-in in force: one query, for an administrator's list. */
    @Transactional(readOnly = true)
    public Set<UUID> enabledAmong(Collection<UUID> userIds) {
        return userIds.isEmpty() ? Set.of() : Set.copyOf(totps.findConfirmedAmong(userIds));
    }

    /** Whether the administration area must turn this account away until it has two-step sign-in. */
    @Transactional(readOnly = true)
    public boolean mustSetUpBeforeAdministering(UUID userId) {
        return properties.requireForAdmins() && !totps.existsConfirmed(userId);
    }

    /**
     * Makes a new secret, not yet in force. Starting again before the first code replaces the secret.
     *
     * @throws FieldValidationException on {@code currentPassword} if it is wrong
     * @throws ConflictException        if two-step sign-in is on already
     */
    @Transactional
    public Setup beginSetup(UUID userId, String currentPassword) {
        limits.manage(userId);
        UserResponse user = userService.getActiveAccount(userId);
        requirePassword(user, currentPassword);
        Optional<UserTotp> existing = totps.findById(userId);
        if (existing.isPresent() && existing.get().isConfirmed()) {
            throw new ConflictException("Two-step sign-in is already on. Turn it off first if you want to set it up again.");
        }
        byte[] secret = new byte[SECRET_BYTES];
        random.nextBytes(secret);
        String encrypted = vault.encrypt(secret, userId);
        if (existing.isPresent()) {
            existing.get().replaceSecret(encrypted);
        } else {
            totps.save(UserTotp.pending(userId, encrypted));
        }
        String key = Base32.encode(secret);
        return new Setup(key, otpauthUri(user.email(), key));
    }

    /**
     * Puts the secret in force once the app shows a right code, and makes the recovery codes (returned once, never again).
     *
     * @throws BusinessRuleException    if no setup was started
     * @throws ConflictException        if two-step sign-in is on already
     * @throws FieldValidationException on {@code code} if it is wrong
     */
    @Transactional
    public List<String> confirm(UUID userId, String code) {
        limits.manage(userId);
        userService.requireActive(userId);
        UserTotp totp = totps.findById(userId).orElseThrow(() -> new BusinessRuleException("Start the setup first."));
        if (totp.isConfirmed()) {
            throw new ConflictException("Two-step sign-in is already on.");
        }
        long step = matchCode(totp, code);
        if (step < 0) {
            throw new FieldValidationException("code", CODE_REFUSED);
        }
        totp.confirm(clock.instant(), step);
        log.info("User {} turned on two-step sign-in", userId);
        return makeRecoveryCodes(userId);
    }

    /**
     * Turns two-step sign-in off. Needs the password and a current code or an unused recovery code.
     *
     * @throws ConflictException if it is not on
     */
    @Transactional
    public void disable(UUID userId, String currentPassword, String code) {
        requireCredentials(userId, currentPassword, code);
        removeAll(userId);
        log.info("User {} turned off two-step sign-in", userId);
    }

    /** Replaces the recovery codes with new ones (the old ones stop working). Needs the password and a current code or recovery code. */
    @Transactional
    public List<String> regenerateRecoveryCodes(UUID userId, String currentPassword, String code) {
        requireCredentials(userId, currentPassword, code);
        return makeRecoveryCodes(userId);
    }

    /** Removes the protection from an account whose owner lost both the phone and the recovery codes. Called by an administrator. */
    @Transactional
    public boolean reset(UUID userId) {
        boolean existed = totps.existsById(userId);
        if (existed) {
            removeAll(userId);
            log.info("Two-step sign-in of user {} was reset by an administrator", userId);
        }
        return existed;
    }

    /**
     * Makes sure the person at the keyboard is the owner before something that cannot be undone (deleting the account): the password and,
     * when two-step sign-in is on, a current code or an unused recovery code. Counts against the same limit as the setup screen.
     *
     * @throws FieldValidationException on {@code currentPassword} or {@code code} if it is wrong or missing
     */
    @Transactional
    public void requireIdentity(UUID userId, String currentPassword, String code) {
        limits.manage(userId);
        UserResponse user = userService.getActiveAccount(userId);
        requirePassword(user, currentPassword);
        if (totps.existsConfirmed(userId) && !verifyForSignIn(userId, code)) {
            throw new FieldValidationException("code", CODE_REFUSED);
        }
    }

    /**
     * Checks the second step of a sign-in: the six digits of the app, or an unused recovery code. A code of the app works once (and
     * not for an earlier time step than the last one used); a recovery code works once. Never throws for a wrong code.
     */
    @Transactional
    public boolean verifyForSignIn(UUID userId, String code) {
        if (code == null) {
            return false;
        }
        String normalised = normalise(code);
        if (Totp.looksLikeCode(normalised)) {
            Optional<UserTotp> totp = totps.findById(userId).filter(UserTotp::isConfirmed);
            if (totp.isEmpty()) {
                return false;
            }
            long step = Totp.match(vault.decrypt(totp.get().getSecretEncrypted(), userId), normalised, Totp.stepAt(clock.instant()));
            return step >= 0 && totps.advanceStep(userId, step) == 1;
        }
        if (looksLikeRecoveryCode(normalised)) {
            return recoveryCodes.consume(userId, vault.hashRecoveryCode(normalised), clock.instant()) == 1;
        }
        return false;
    }

    // ------------------------------------------------------------------------------------------------------------ internals

    private void requireCredentials(UUID userId, String currentPassword, String code) {
        limits.manage(userId);
        UserResponse user = userService.getActiveAccount(userId);
        requirePassword(user, currentPassword);
        if (!totps.existsConfirmed(userId)) {
            throw new ConflictException("Two-step sign-in is not on.");
        }
        if (!verifyForSignIn(userId, code)) {
            throw new FieldValidationException("code", CODE_REFUSED);
        }
    }

    private void requirePassword(UserResponse user, String password) {
        try {
            authenticationManager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(user.email(), password));
        } catch (BadCredentialsException ex) {
            // A 400 on the field, not a 401: a 401 would make the web app think its access token expired.
            throw new FieldValidationException("currentPassword", "This is not your current password.");
        } catch (LockedException | DisabledException ex) {
            throw new ForbiddenException("This account is locked or suspended.");
        }
    }

    /** The time step the code belongs to, or -1. */
    private long matchCode(UserTotp totp, String code) {
        String normalised = normalise(code);
        if (!Totp.looksLikeCode(normalised)) {
            return -1;
        }
        return Totp.match(vault.decrypt(totp.getSecretEncrypted(), totp.getUserId()), normalised, Totp.stepAt(clock.instant()));
    }

    private void removeAll(UUID userId) {
        recoveryCodes.deleteAllFor(userId);
        totps.deleteById(userId);
        totps.flush();
    }

    private List<String> makeRecoveryCodes(UUID userId) {
        recoveryCodes.deleteAllFor(userId);
        List<String> shown = new ArrayList<>();
        List<RecoveryCode> stored = new ArrayList<>();
        for (int i = 0; i < properties.recoveryCodes(); i++) {
            StringBuilder code = new StringBuilder();
            for (int c = 0; c < RECOVERY_CODE_LENGTH; c++) {
                code.append(Base32.ALPHABET.charAt(random.nextInt(Base32.ALPHABET.length())));
            }
            stored.add(RecoveryCode.of(userId, vault.hashRecoveryCode(code.toString())));
            shown.add(code.substring(0, RECOVERY_CODE_LENGTH / 2) + "-" + code.substring(RECOVERY_CODE_LENGTH / 2));
        }
        recoveryCodes.saveAll(stored);
        return shown;
    }

    private String otpauthUri(String email, String key) {
        return "otpauth://totp/" + encode(properties.issuer()) + ":" + encode(email)
                + "?secret=" + key + "&issuer=" + encode(properties.issuer()) + "&algorithm=SHA1&digits=" + Totp.DIGITS + "&period=" + Totp.STEP_SECONDS;
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** Spaces and hyphens are what people type or copy along; case does not matter. */
    private static String normalise(String code) {
        return code.replace(" ", "").replace("-", "").strip().toUpperCase(Locale.ROOT);
    }

    private static boolean looksLikeRecoveryCode(String normalised) {
        if (normalised.length() != RECOVERY_CODE_LENGTH) {
            return false;
        }
        for (int i = 0; i < normalised.length(); i++) {
            if (Base32.ALPHABET.indexOf(normalised.charAt(i)) < 0) {
                return false;
            }
        }
        return true;
    }
}
