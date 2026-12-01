package com.resalemarket.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.resalemarket.auth.dto.ChangePasswordRequest;
import com.resalemarket.auth.dto.LoginRequest;
import com.resalemarket.auth.dto.RegisterRequest;
import com.resalemarket.auth.dto.TwoStepLoginRequest;
import com.resalemarket.auth.entity.RevocationReason;
import com.resalemarket.common.exception.FieldValidationException;
import com.resalemarket.auth.twostep.TwoStepChallenges;
import com.resalemarket.auth.twostep.TwoStepRateLimits;
import com.resalemarket.auth.twostep.TwoStepService;
import com.resalemarket.common.config.LegalProperties;
import com.resalemarket.common.exception.ForbiddenException;
import com.resalemarket.common.exception.InvalidTokenException;
import com.resalemarket.common.exception.UnauthorizedException;
import com.resalemarket.user.UserService;
import com.resalemarket.user.dto.NewUser;
import com.resalemarket.user.dto.UserResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final ClientInfo CLIENT = new ClientInfo("203.0.113.7", "Mozilla/5.0");
    private static final UUID USER_ID = UUID.randomUUID();

    @Mock
    private UserService userService;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private AuthenticationManager authenticationManager;

    @Mock
    private AccessTokenService accessTokens;

    @Mock
    private RefreshTokenService refreshTokens;

    @Mock
    private TwoStepService twoStep;

    @Mock
    private TwoStepChallenges twoStepChallenges;

    @Mock
    private TwoStepRateLimits twoStepRateLimits;

    private AuthService service;

    /** What the screening is told a password is: not breached unless a test says so. */
    private volatile boolean breached;

    private final UserResponse user = new UserResponse(
            USER_ID, "sita@example.com", "Sita", null, false, null, null, null, null, Instant.now(), List.of("ROLE_USER"));

    @BeforeEach
    void setUp() {
        AuthProperties properties = new AuthProperties(
                Duration.ofDays(14),
                Duration.ofSeconds(10),
                new AuthProperties.RefreshCookie("refresh_token", true, "Strict", "/api/v1/auth"),
                Duration.ofHours(1),
                3,
                Duration.ofMinutes(20),
                new AuthProperties.RateLimits(null, null, null, null, null, null));
        service = new AuthService(
                userService, passwordEncoder, authenticationManager, accessTokens, refreshTokens, properties,
                new PasswordScreening(password -> breached),
                twoStep, twoStepChallenges, twoStepRateLimits,
                new LegalProperties("ResaleMarket", "", "2026-12-01"));
    }

    private Authentication authenticated() {
        return UsernamePasswordAuthenticationToken.authenticated("sita@example.com", null, List.of());
    }

    // --- register ---------------------------------------------------------------------------------------------------

    @Test
    void hashesThePasswordAndHandsOnlyTheHashToTheUserModule() {
        when(passwordEncoder.encode("correct horse")).thenReturn("{bcrypt}hashed");
        when(userService.createUser(any(NewUser.class))).thenReturn(user);

        UserResponse result =
                service.register(new RegisterRequest("sita@example.com", "correct horse", "Sita", "9812345678", true));

        ArgumentCaptor<NewUser> handedOn = ArgumentCaptor.forClass(NewUser.class);
        verify(userService).createUser(handedOn.capture());
        assertThat(handedOn.getValue().passwordHash()).isEqualTo("{bcrypt}hashed");
        assertThat(handedOn.getValue().email()).isEqualTo("sita@example.com");
        assertThat(handedOn.getValue().displayName()).isEqualTo("Sita");
        assertThat(handedOn.getValue().phone()).isEqualTo("9812345678");
        assertThat(handedOn.getValue().acceptedTermsVersion()).as("the version of the terms the person agreed to").isEqualTo("2026-12-01");
        assertThat(handedOn.getValue().toString()).doesNotContain("hashed", "correct horse");
        assertThat(result).isSameAs(user);
    }

    private static AuthSession signedIn(LoginResult result) {
        assertThat(result).isInstanceOf(LoginResult.SignedIn.class);
        return ((LoginResult.SignedIn) result).session();
    }

    // --- login ------------------------------------------------------------------------------------------------------

    @Test
    void loginChecksTheCredentialsThenIssuesBothTokens() {
        when(authenticationManager.authenticate(any())).thenReturn(authenticated());
        when(userService.findActiveByEmail("sita@example.com")).thenReturn(Optional.of(user));
        when(refreshTokens.start(USER_ID, CLIENT)).thenReturn("refresh-token");
        when(accessTokens.issue(user)).thenReturn(new AccessTokenService.AccessToken("access-token", 900));

        AuthSession session = signedIn(service.login(new LoginRequest("sita@example.com", "correct horse"), CLIENT));

        ArgumentCaptor<Authentication> attempt = ArgumentCaptor.forClass(Authentication.class);
        verify(authenticationManager).authenticate(attempt.capture());
        assertThat(attempt.getValue().isAuthenticated()).isFalse();
        assertThat(attempt.getValue().getPrincipal()).isEqualTo("sita@example.com");
        assertThat(attempt.getValue().getCredentials()).isEqualTo("correct horse");

        assertThat(session.refreshToken()).isEqualTo("refresh-token");
        assertThat(session.response().accessToken()).isEqualTo("access-token");
        assertThat(session.response().tokenType()).isEqualTo("Bearer");
        assertThat(session.response().expiresIn()).isEqualTo(900);
        assertThat(session.response().user()).isSameAs(user);
        assertThat(session.toString()).doesNotContain("refresh-token", "access-token");
    }

    @Test
    void anAccountWithTwoStepGetsAChallengeAfterThePasswordAndNoSessionYet() {
        when(authenticationManager.authenticate(any())).thenReturn(authenticated());
        when(userService.findActiveByEmail("sita@example.com")).thenReturn(Optional.of(user));
        when(twoStep.isEnabled(USER_ID)).thenReturn(true);
        when(twoStepChallenges.issue(USER_ID)).thenReturn("the-challenge");
        when(twoStepChallenges.ttlSeconds()).thenReturn(300L);

        LoginResult result = service.login(new LoginRequest("sita@example.com", "correct horse"), CLIENT);

        assertThat(result).isEqualTo(new LoginResult.SecondStepRequired("the-challenge", 300));
        assertThat(result.toString()).doesNotContain("the-challenge");
        // No session, no token, and the wrong-password count is not cleared by a password step that is only half of the sign-in.
        verifyNoInteractions(refreshTokens, accessTokens);
        verify(userService, never()).recordSuccessfulLogin(any());
    }

    // --- the second step ----------------------------------------------------------------------------------------------

    private static final TwoStepLoginRequest SECOND_STEP = new TwoStepLoginRequest("the-challenge", "123456");

    @Test
    void aRightCodeStartsTheSessionLikeANormalLogin() {
        when(twoStepChallenges.verify("the-challenge")).thenReturn(Optional.of(USER_ID));
        when(userService.findActiveById(USER_ID)).thenReturn(Optional.of(user));
        when(twoStep.verifyForSignIn(USER_ID, "123456")).thenReturn(true);
        when(refreshTokens.start(USER_ID, CLIENT)).thenReturn("refresh-token");
        when(accessTokens.issue(user)).thenReturn(new AccessTokenService.AccessToken("access-token", 900));

        AuthSession session = service.completeTwoStep(SECOND_STEP, CLIENT);

        assertThat(session.refreshToken()).isEqualTo("refresh-token");
        assertThat(session.response().accessToken()).isEqualTo("access-token");
        verify(twoStepRateLimits).verify(USER_ID);
        verify(userService).recordSuccessfulLogin(USER_ID);
    }

    @Test
    void aWrongCodeIsAFieldErrorThatCountsLikeAWrongPassword() {
        when(twoStepChallenges.verify("the-challenge")).thenReturn(Optional.of(USER_ID));
        when(userService.findActiveById(USER_ID)).thenReturn(Optional.of(user));
        when(twoStep.verifyForSignIn(USER_ID, "123456")).thenReturn(false);

        assertThatThrownBy(() -> service.completeTwoStep(SECOND_STEP, CLIENT))
                .isInstanceOf(FieldValidationException.class)
                .satisfies(ex -> assertThat(((FieldValidationException) ex).getViolations().get(0).field()).isEqualTo("code"));

        verify(userService).recordFailedLogin("sita@example.com", 3, Duration.ofMinutes(20));
        verifyNoInteractions(refreshTokens, accessTokens);
        verify(userService, never()).recordSuccessfulLogin(any());
    }

    @Test
    void aForgedOrExpiredChallengeSendsThePersonBackToThePassword() {
        when(twoStepChallenges.verify("the-challenge")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.completeTwoStep(SECOND_STEP, CLIENT))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessage(AuthService.CHALLENGE_EXPIRED);

        verifyNoInteractions(twoStepRateLimits, refreshTokens);
        verify(twoStep, never()).verifyForSignIn(any(), any());
    }

    @Test
    void aLockedAccountDoesNotEvenTryTheCode() {
        when(twoStepChallenges.verify("the-challenge")).thenReturn(Optional.of(USER_ID));
        when(userService.findActiveById(USER_ID)).thenReturn(Optional.of(user));
        when(userService.isLockedOut(USER_ID)).thenReturn(true);

        assertThatThrownBy(() -> service.completeTwoStep(SECOND_STEP, CLIENT)).isInstanceOf(ForbiddenException.class);

        verify(twoStep, never()).verifyForSignIn(any(), any());
    }

    @Test
    void anAccountSuspendedSinceThePasswordStepIsTurnedAway() {
        when(twoStepChallenges.verify("the-challenge")).thenReturn(Optional.of(USER_ID));
        when(userService.findActiveById(USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.completeTwoStep(SECOND_STEP, CLIENT)).isInstanceOf(UnauthorizedException.class);

        verify(twoStep, never()).verifyForSignIn(any(), any());
    }

    @Test
    void aWrongPasswordIsRefusedAndNoTokenIsIssued() {
        when(authenticationManager.authenticate(any())).thenThrow(new BadCredentialsException("bad"));

        assertThatThrownBy(() -> service.login(new LoginRequest("sita@example.com", "wrong"), CLIENT))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid email or password.");

        verifyNoInteractions(accessTokens, refreshTokens);
        verify(userService, never()).recordSuccessfulLogin(any());
    }

    @Test
    void aWrongPasswordIsCountedAgainstTheAccountWithTheConfiguredLimits() {
        when(authenticationManager.authenticate(any())).thenThrow(new BadCredentialsException("bad"));

        assertThatThrownBy(() -> service.login(new LoginRequest("sita@example.com", "wrong"), CLIENT))
                .isInstanceOf(UnauthorizedException.class);

        verify(userService).recordFailedLogin("sita@example.com", 3, Duration.ofMinutes(20));
    }

    @Test
    void anUnknownAddressIsAnsweredLikeAWrongPassword() {
        // The user module ignores unknown addresses, so the service has nothing that tells the two cases apart.
        when(authenticationManager.authenticate(any())).thenThrow(new BadCredentialsException("bad"));

        assertThatThrownBy(() -> service.login(new LoginRequest("nobody@example.com", "whatever"), CLIENT))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid email or password.");

        verify(userService).recordFailedLogin("nobody@example.com", 3, Duration.ofMinutes(20));
    }

    @Test
    void aSuccessfulLoginResetsTheCountAndRecordsTheTime() {
        when(authenticationManager.authenticate(any())).thenReturn(authenticated());
        when(userService.findActiveByEmail("sita@example.com")).thenReturn(Optional.of(user));
        when(refreshTokens.start(USER_ID, CLIENT)).thenReturn("refresh-token");
        when(accessTokens.issue(user)).thenReturn(new AccessTokenService.AccessToken("access-token", 900));

        service.login(new LoginRequest("sita@example.com", "correct horse"), CLIENT);

        verify(userService).recordSuccessfulLogin(USER_ID);
        verify(userService, never()).recordFailedLogin(any(), org.mockito.ArgumentMatchers.anyInt(), any());
    }

    @Test
    void aSuspendedOrLockedAccountDoesNotCountTheCorrectPasswordAsAFailure() {
        when(authenticationManager.authenticate(any()))
                .thenThrow(new DisabledException("disabled"))
                .thenThrow(new LockedException("locked"));

        assertThatThrownBy(() -> service.login(new LoginRequest("sita@example.com", "correct horse"), CLIENT))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.login(new LoginRequest("sita@example.com", "correct horse"), CLIENT))
                .isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(userService);
    }

    @Test
    void aSuspendedAccountIsToldSoOnlyAfterTheCorrectPassword() {
        when(authenticationManager.authenticate(any())).thenThrow(new DisabledException("disabled"));

        assertThatThrownBy(() -> service.login(new LoginRequest("sita@example.com", "correct horse"), CLIENT))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("This account has been suspended.");

        verifyNoInteractions(accessTokens, refreshTokens);
    }

    @Test
    void aLockedAccountIsRefusedWithoutTokens() {
        when(authenticationManager.authenticate(any())).thenThrow(new LockedException("locked"));

        assertThatThrownBy(() -> service.login(new LoginRequest("sita@example.com", "correct horse"), CLIENT))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("temporarily locked");

        verifyNoInteractions(accessTokens, refreshTokens);
    }

    @Test
    void anInfrastructureFailureIsNotDisguisedAsWrongCredentials() {
        InternalAuthenticationServiceException outage = new InternalAuthenticationServiceException("database down");
        when(authenticationManager.authenticate(any())).thenThrow(outage);

        assertThatThrownBy(() -> service.login(new LoginRequest("sita@example.com", "correct horse"), CLIENT))
                .isSameAs(outage);
    }

    @Test
    void anAccountThatDisappearsDuringLoginIsRefused() {
        when(authenticationManager.authenticate(any())).thenReturn(authenticated());
        when(userService.findActiveByEmail("sita@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.login(new LoginRequest("sita@example.com", "correct horse"), CLIENT))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid email or password.");

        verifyNoInteractions(accessTokens, refreshTokens);
    }

    // --- refresh ----------------------------------------------------------------------------------------------------

    @Test
    void refreshRotatesTheTokenAndIssuesANewAccessToken() {
        when(refreshTokens.rotate("old-refresh", CLIENT))
                .thenReturn(Optional.of(new RefreshTokenService.Rotation(USER_ID, "new-refresh")));
        when(userService.findActiveById(USER_ID)).thenReturn(Optional.of(user));
        when(accessTokens.issue(user)).thenReturn(new AccessTokenService.AccessToken("access-token", 900));

        AuthSession session = service.refresh("old-refresh", CLIENT);

        assertThat(session.refreshToken()).isEqualTo("new-refresh");
        assertThat(session.response().accessToken()).isEqualTo("access-token");
        assertThat(session.response().user()).isSameAs(user);
    }

    @Test
    void refreshAfterATabRaceKeepsTheCookieAsItIs() {
        when(refreshTokens.rotate("raced", CLIENT)).thenReturn(Optional.of(new RefreshTokenService.Rotation(USER_ID, null)));
        when(userService.findActiveById(USER_ID)).thenReturn(Optional.of(user));
        when(accessTokens.issue(user)).thenReturn(new AccessTokenService.AccessToken("access-token", 900));

        AuthSession session = service.refresh("raced", CLIENT);

        assertThat(session.refreshToken()).isNull();
        assertThat(session.response().accessToken()).isEqualTo("access-token");
    }

    @Test
    void refreshWithoutACookieIsRefusedWithoutTouchingTheDatabase() {
        assertThatThrownBy(() -> service.refresh(null, CLIENT))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Your session has expired. Please sign in again.");
        assertThatThrownBy(() -> service.refresh("  ", CLIENT)).isInstanceOf(UnauthorizedException.class);

        verifyNoInteractions(refreshTokens, userService, accessTokens);
    }

    @Test
    void refreshWithARefusedTokenIsRefused() {
        when(refreshTokens.rotate("stale", CLIENT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.refresh("stale", CLIENT)).isInstanceOf(UnauthorizedException.class);

        verifyNoInteractions(userService, accessTokens);
    }

    @Test
    void refreshIsRefusedWhenTheAccountMayNoLongerSignIn() {
        when(refreshTokens.rotate("valid", CLIENT)).thenReturn(Optional.of(new RefreshTokenService.Rotation(USER_ID, "new")));
        when(userService.findActiveById(USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.refresh("valid", CLIENT)).isInstanceOf(UnauthorizedException.class);

        verifyNoInteractions(accessTokens);
    }

    // --- logout -----------------------------------------------------------------------------------------------------

    @Test
    void logoutRevokesTheSession() {
        service.logout("current");

        verify(refreshTokens).revoke("current");
    }

    @Test
    void logoutAllRevokesEverySessionOfTheUser() {
        service.logoutAll(USER_ID);

        verify(refreshTokens).revokeAll(USER_ID);
    }

    @Test
    void logoutWithoutATokenIsANoOp() {
        service.logout(null);
        service.logout(" ");

        verifyNoInteractions(refreshTokens);
    }

    @Test
    void aPasswordThatContainsTheAddressOrTheNameIsRefusedBeforeAnythingIsHashedOrStored() {
        assertThatThrownBy(() -> service.register(new RegisterRequest("sita@example.com", "sita-loves-her-garden", "Sita", null, true)))
                .isInstanceOf(FieldValidationException.class)
                .satisfies(ex -> assertThat(((FieldValidationException) ex).getViolations().get(0).field()).isEqualTo("password"));

        verifyNoInteractions(passwordEncoder);
        verify(userService, never()).createUser(any());
    }

    @Test
    void aPasswordFromAPublishedBreachIsRefusedOnRegistration() {
        breached = true;

        assertThatThrownBy(() -> service.register(new RegisterRequest("sita@example.com", "my tea garden is far away", "Sita", null, true)))
                .isInstanceOf(FieldValidationException.class)
                .hasMessage("One or more fields are invalid.");

        verify(userService, never()).createUser(any());
    }

    @Test
    void aNewPasswordFromABreachOrWithTheMembersNameIsRefusedAndNothingChanges() {
        when(userService.getActiveAccount(USER_ID)).thenReturn(user);
        when(authenticationManager.authenticate(any())).thenReturn(authenticated());
        breached = true;

        assertThatThrownBy(() -> service.changePassword(USER_ID, new ChangePasswordRequest("correct horse", "my tea garden is far away")))
                .isInstanceOf(FieldValidationException.class);
        breached = false;
        assertThatThrownBy(() -> service.changePassword(USER_ID, new ChangePasswordRequest("correct horse", "sita and her tea garden")))
                .isInstanceOf(FieldValidationException.class);

        verify(userService, never()).replacePassword(any(), any());
        verify(refreshTokens, never()).revokeAll(any(), any());
    }

    // --- change password --------------------------------------------------------------------------------------------

    @Test
    void changingThePasswordChecksTheCurrentOneStoresTheNewHashAndEndsEverySession() {
        when(userService.getActiveAccount(USER_ID)).thenReturn(user);
        when(authenticationManager.authenticate(any())).thenReturn(authenticated());
        when(passwordEncoder.encode("a brand new password")).thenReturn("{bcrypt}new-hash");

        service.changePassword(USER_ID, new ChangePasswordRequest("correct horse", "a brand new password"));

        ArgumentCaptor<Authentication> attempt = ArgumentCaptor.forClass(Authentication.class);
        verify(authenticationManager).authenticate(attempt.capture());
        assertThat(attempt.getValue().getPrincipal()).isEqualTo("sita@example.com");
        assertThat(attempt.getValue().getCredentials()).isEqualTo("correct horse");
        verify(userService).replacePassword(USER_ID, "{bcrypt}new-hash");
        verify(refreshTokens).revokeAll(USER_ID, RevocationReason.PASSWORD_CHANGED);
    }

    @Test
    void aWrongCurrentPasswordIsAFieldErrorNotA401AndChangesNothing() {
        when(userService.getActiveAccount(USER_ID)).thenReturn(user);
        when(authenticationManager.authenticate(any())).thenThrow(new BadCredentialsException("bad"));

        assertThatThrownBy(() -> service.changePassword(USER_ID, new ChangePasswordRequest("wrong", "a brand new password")))
                .isInstanceOfSatisfying(FieldValidationException.class, ex -> {
                    assertThat(ex.getStatus().value()).isEqualTo(400);
                    assertThat(ex.getViolations()).singleElement().satisfies(violation -> {
                        assertThat(violation.field()).isEqualTo("currentPassword");
                        assertThat(violation.message()).isEqualTo("This is not your current password.");
                    });
                });

        verify(userService, never()).replacePassword(any(), any());
        verifyNoInteractions(refreshTokens);
    }

    @Test
    void theNewPasswordMustDifferFromTheCurrentOne() {
        when(userService.getActiveAccount(USER_ID)).thenReturn(user);
        when(authenticationManager.authenticate(any())).thenReturn(authenticated());

        assertThatThrownBy(() -> service.changePassword(USER_ID, new ChangePasswordRequest("same password", "same password")))
                .isInstanceOfSatisfying(FieldValidationException.class,
                        ex -> assertThat(ex.getViolations().get(0).field()).isEqualTo("newPassword"));

        verify(userService, never()).replacePassword(any(), any());
        verifyNoInteractions(refreshTokens);
    }

    @Test
    void aLockedAccountCannotChangeItsPasswordAndGets403NotAnUnauthorizedLoop() {
        when(userService.getActiveAccount(USER_ID)).thenReturn(user);
        when(authenticationManager.authenticate(any())).thenThrow(new LockedException("locked"));

        assertThatThrownBy(() -> service.changePassword(USER_ID, new ChangePasswordRequest("correct horse", "a brand new password")))
                .isInstanceOf(ForbiddenException.class);

        verify(userService, never()).replacePassword(any(), any());
    }

    @Test
    void anAccountThatIsNoLongerActiveEndsTheSession() {
        when(userService.getActiveAccount(USER_ID)).thenThrow(new UnauthorizedException("Your session has expired."));

        assertThatThrownBy(() -> service.changePassword(USER_ID, new ChangePasswordRequest("correct horse", "a brand new password")))
                .isInstanceOf(UnauthorizedException.class);

        verifyNoInteractions(authenticationManager, passwordEncoder, refreshTokens);
    }
}
