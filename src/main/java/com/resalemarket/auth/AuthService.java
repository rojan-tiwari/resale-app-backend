package com.resalemarket.auth;

import com.resalemarket.auth.dto.AuthResponse;
import com.resalemarket.auth.dto.ChangePasswordRequest;
import com.resalemarket.auth.dto.LoginRequest;
import com.resalemarket.auth.dto.RegisterRequest;
import com.resalemarket.auth.dto.TwoStepLoginRequest;
import com.resalemarket.auth.entity.RevocationReason;
import com.resalemarket.auth.twostep.TwoStepChallenges;
import com.resalemarket.auth.twostep.TwoStepRateLimits;
import com.resalemarket.auth.twostep.TwoStepService;
import com.resalemarket.common.config.LegalProperties;
import com.resalemarket.common.exception.FieldValidationException;
import com.resalemarket.common.exception.ForbiddenException;
import com.resalemarket.common.exception.InvalidTokenException;
import com.resalemarket.common.exception.UnauthorizedException;
import com.resalemarket.user.UserService;
import com.resalemarket.user.dto.NewUser;
import com.resalemarket.user.dto.UserResponse;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Authentication use cases: registration, login, refresh, logout and changing the password. Passwords never leave this
 * service in plain text, and the {@code user} module is only ever reached through {@link UserService}.
 *
 * <p>Deliberately not {@code @Transactional} as a whole: each call into a collaborator is its own transaction, so a token
 * revocation or a wrong-password count recorded while a request is being refused is committed even though the request
 * then fails. {@link #changePassword} is the exception, because its steps must succeed or fail together.
 */
@Service
public class AuthService {

    /** The same words for an unknown address and a wrong password, so the endpoint cannot be used to find accounts. */
    static final String INVALID_CREDENTIALS = "Invalid email or password.";

    static final String SESSION_EXPIRED = "Your session has expired. Please sign in again.";

    static final String CHALLENGE_EXPIRED = "Your sign-in took too long. Please sign in again.";

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserService userService;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final AccessTokenService accessTokens;
    private final RefreshTokenService refreshTokens;
    private final AuthProperties properties;
    private final PasswordScreening passwordScreening;
    private final TwoStepService twoStep;
    private final TwoStepChallenges twoStepChallenges;
    private final TwoStepRateLimits twoStepRateLimits;
    private final LegalProperties legal;

    public AuthService(
            UserService userService,
            PasswordEncoder passwordEncoder,
            AuthenticationManager authenticationManager,
            AccessTokenService accessTokens,
            RefreshTokenService refreshTokens,
            AuthProperties properties,
            PasswordScreening passwordScreening,
            TwoStepService twoStep,
            TwoStepChallenges twoStepChallenges,
            TwoStepRateLimits twoStepRateLimits,
            LegalProperties legal) {
        this.userService = userService;
        this.passwordEncoder = passwordEncoder;
        this.authenticationManager = authenticationManager;
        this.accessTokens = accessTokens;
        this.refreshTokens = refreshTokens;
        this.properties = properties;
        this.passwordScreening = passwordScreening;
        this.twoStep = twoStep;
        this.twoStepChallenges = twoStepChallenges;
        this.twoStepRateLimits = twoStepRateLimits;
        this.legal = legal;
    }

    /**
     * Creates an account. The plain password is hashed here and goes no further; the user module only ever sees the hash.
     *
     * @throws com.resalemarket.common.exception.ConflictException if the e-mail address is already registered
     */
    public UserResponse register(RegisterRequest request) {
        passwordScreening.require("password", request.password(), request.email(), request.displayName());
        String passwordHash = passwordEncoder.encode(request.password());
        UserResponse user = userService.createUser(
                new NewUser(request.email(), passwordHash, request.displayName(), request.phone(), legal.termsVersion()));
        log.info("Registered user {}", user.id());
        return user;
    }

    /**
     * Signs a person in and starts a new session. A wrong password is counted against the account, and enough of them in a
     * row lock it for a while ({@code app.auth.max-failed-logins}, {@code app.auth.lockout-duration}); a correct one resets the count.
     * The lock is only ever revealed to someone who knows the password: a wrong password still gets the plain 401.
     *
     * <p>An account with two-step sign-in does not get a session here: the answer is a challenge, and the session starts when
     * {@link #completeTwoStep} has seen a right code. The wrong-password count is then <em>not</em> cleared by the password step (only
     * by the whole sign-in), so a wrong code counts towards the same lock-out as a wrong password.
     *
     * @throws UnauthorizedException if the address is unknown or the password is wrong (the same answer for both)
     * @throws ForbiddenException    if the password is right but the account is suspended or locked
     */
    public LoginResult login(LoginRequest request, ClientInfo client) {
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(request.email(), request.password()));
        } catch (DisabledException ex) {
            throw new ForbiddenException("This account has been suspended.");
        } catch (LockedException ex) {
            throw new ForbiddenException("This account is temporarily locked. Please try again later.");
        } catch (BadCredentialsException ex) {
            // An unknown address is ignored there, so this does not tell the two cases apart either.
            userService.recordFailedLogin(request.email(), properties.maxFailedLogins(), properties.lockoutDuration());
            throw new UnauthorizedException(INVALID_CREDENTIALS);
        }

        UserResponse user = userService.findActiveByEmail(authentication.getName())
                .orElseThrow(() -> new UnauthorizedException(INVALID_CREDENTIALS));
        if (twoStep.isEnabled(user.id())) {
            return new LoginResult.SecondStepRequired(twoStepChallenges.issue(user.id()), twoStepChallenges.ttlSeconds());
        }
        return new LoginResult.SignedIn(startSession(user, client));
    }

    /**
     * The second step: the challenge from {@link #login} and a code from the authenticator app (or an unused recovery code). A wrong code is a
     * field error and counts like a wrong password towards the lock-out; codes are also limited per account.
     *
     * @throws InvalidTokenException    if the challenge is forged or older than a few minutes (the person starts again from the password)
     * @throws FieldValidationException on {@code code} if it is wrong
     * @throws ForbiddenException       if the account is locked
     * @throws UnauthorizedException    if the account may no longer sign in
     */
    public AuthSession completeTwoStep(TwoStepLoginRequest request, ClientInfo client) {
        UUID userId = twoStepChallenges.verify(request.challenge()).orElseThrow(() -> new InvalidTokenException(CHALLENGE_EXPIRED));
        twoStepRateLimits.verify(userId);
        UserResponse user = userService.findActiveById(userId).orElseThrow(() -> new UnauthorizedException(INVALID_CREDENTIALS));
        if (userService.isLockedOut(userId)) {
            throw new ForbiddenException("This account is temporarily locked. Please try again later.");
        }
        if (!twoStep.verifyForSignIn(userId, request.code())) {
            userService.recordFailedLogin(user.email(), properties.maxFailedLogins(), properties.lockoutDuration());
            throw new FieldValidationException("code", TwoStepService.CODE_REFUSED);
        }
        return startSession(user, client);
    }

    private AuthSession startSession(UserResponse user, ClientInfo client) {
        userService.recordSuccessfulLogin(user.id());
        String refreshToken = refreshTokens.start(user.id(), client);
        log.info("User {} signed in", user.id());
        return new AuthSession(authResponse(user), refreshToken);
    }

    /**
     * Exchanges the refresh token from the cookie for a new one and a new access token. This is also how the browser
     * restores the session when the page is loaded.
     *
     * @param refreshToken the cookie value, or {@code null} when the browser sent none
     * @throws UnauthorizedException if the token is missing, unknown, expired, revoked or reused, or the account may
     *     no longer sign in
     */
    public AuthSession refresh(String refreshToken, ClientInfo client) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new UnauthorizedException(SESSION_EXPIRED);
        }
        RefreshTokenService.Rotation rotation = refreshTokens.rotate(refreshToken, client)
                .orElseThrow(() -> new UnauthorizedException(SESSION_EXPIRED));
        // The account is read again on every refresh, so a suspension ends the session within one access-token lifetime.
        UserResponse user = userService.findActiveById(rotation.userId())
                .orElseThrow(() -> new UnauthorizedException(SESSION_EXPIRED));
        return new AuthSession(authResponse(user), rotation.token());
    }

    /** Ends the session the refresh token belongs to. Always succeeds: signing out twice, or with no token, is fine. */
    public void logout(String refreshToken) {
        if (refreshToken != null && !refreshToken.isBlank()) {
            refreshTokens.revoke(refreshToken);
        }
    }

    /**
     * Ends every session of the user on every device, this one included. Used when a phone is lost, or someone is not
     * sure who else is signed in. Access tokens that were already issued stay valid until they expire (at most 15 minutes).
     */
    public void logoutAll(UUID userId) {
        int ended = refreshTokens.revokeAll(userId);
        log.info("User {} signed out of all devices ({} session(s) ended)", userId, ended);
    }

    /**
     * Changes the password of a signed-in person and ends every session, this one included (the screen then asks them to
     * sign in with the new password). Needs the current password, so a stolen access token alone is not enough to take the
     * account over. One transaction: the new hash and the end of the sessions happen together or not at all.
     *
     * @throws FieldValidationException on {@code currentPassword} if it is wrong, or on {@code newPassword} if it is the same
     * @throws ForbiddenException       if the account is locked or suspended
     */
    @Transactional
    public void changePassword(UUID userId, ChangePasswordRequest request) {
        UserResponse user = userService.getActiveAccount(userId);
        try {
            authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(user.email(), request.currentPassword()));
        } catch (BadCredentialsException ex) {
            // A 400 on the field, not a 401: a 401 would make the web app think its access token expired and retry.
            throw new FieldValidationException("currentPassword", "This is not your current password.");
        } catch (LockedException | DisabledException ex) {
            throw new ForbiddenException("This account is locked or suspended.");
        }
        if (request.currentPassword().equals(request.newPassword())) {
            throw new FieldValidationException("newPassword", "Choose a password that is different from your current one.");
        }

        passwordScreening.require("newPassword", request.newPassword(), user.email(), user.displayName());
        userService.replacePassword(userId, passwordEncoder.encode(request.newPassword()));
        int ended = refreshTokens.revokeAll(userId, RevocationReason.PASSWORD_CHANGED);
        log.info("User {} changed their password ({} session(s) ended)", userId, ended);
    }

    private AuthResponse authResponse(UserResponse user) {
        AccessTokenService.AccessToken accessToken = accessTokens.issue(user);
        return new AuthResponse(accessToken.value(), AuthResponse.BEARER, accessToken.expiresInSeconds(), user);
    }
}
