package com.resalemarket.auth.twostep;

import com.resalemarket.auth.twostep.dto.RecoveryCodesResponse;
import com.resalemarket.auth.twostep.dto.TwoStepCodeRequest;
import com.resalemarket.auth.twostep.dto.TwoStepProtectedRequest;
import com.resalemarket.auth.twostep.dto.TwoStepSetupRequest;
import com.resalemarket.auth.twostep.dto.TwoStepSetupResponse;
import com.resalemarket.auth.twostep.dto.TwoStepStatusResponse;
import com.resalemarket.common.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in person's two-step sign-in settings. Everything here needs an access token; nothing is ever cached. */
@RestController
@RequestMapping("/api/v1/users/me/two-step")
@Tag(name = "Two-step sign-in", description = "An authenticator app as a second step after the password")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class TwoStepController {

    private static final CacheControl NO_STORE = CacheControl.noStore();

    private final TwoStepService twoStep;

    public TwoStepController(TwoStepService twoStep) {
        this.twoStep = twoStep;
    }

    @GetMapping
    @Operation(summary = "Is two-step sign-in on?")
    public ResponseEntity<TwoStepStatusResponse> status(Authentication authentication) {
        TwoStepService.Status status = twoStep.status(userId(authentication));
        return ResponseEntity.ok().cacheControl(NO_STORE)
                .body(new TwoStepStatusResponse(status.enabled(), status.recoveryCodesLeft(), status.required()));
    }

    @PostMapping("/setup")
    @Operation(
            summary = "Start setting it up",
            description = "Needs the password. Makes a secret that protects nothing yet: it is shown once, to be typed (or opened as a link) into an "
                    + "authenticator app, and only `enable` with a right code from the app puts it in force. Starting again before that replaces the secret.")
    @ApiResponse(responseCode = "400", description = "Wrong password (VALIDATION_FAILED, field `currentPassword`)")
    @ApiResponse(responseCode = "409", description = "Two-step sign-in is on already (CONFLICT)")
    @ApiResponse(responseCode = "429", description = "Too many attempts (TOO_MANY_REQUESTS)")
    public ResponseEntity<TwoStepSetupResponse> setup(@Valid @RequestBody TwoStepSetupRequest request, Authentication authentication) {
        TwoStepService.Setup setup = twoStep.beginSetup(userId(authentication), request.currentPassword());
        return ResponseEntity.ok().cacheControl(NO_STORE).body(new TwoStepSetupResponse(setup.secret(), setup.otpauthUri()));
    }

    @PostMapping("/enable")
    @Operation(
            summary = "Put it in force",
            description = "Needs a right code from the app. From then on signing in asks for a code. Returns the recovery codes, **once**: "
                    + "they are stored only as hashes and cannot be shown again.")
    @ApiResponse(responseCode = "400", description = "Wrong code (VALIDATION_FAILED, field `code`)")
    @ApiResponse(responseCode = "409", description = "Already on (CONFLICT)")
    @ApiResponse(responseCode = "422", description = "The setup was not started (BUSINESS_RULE_VIOLATION)")
    public ResponseEntity<RecoveryCodesResponse> enable(@Valid @RequestBody TwoStepCodeRequest request, Authentication authentication) {
        return ResponseEntity.ok().cacheControl(NO_STORE)
                .body(new RecoveryCodesResponse(twoStep.confirm(userId(authentication), request.code())));
    }

    @PostMapping("/disable")
    @Operation(
            summary = "Turn it off",
            description = "Needs the password and a current code from the app or an unused recovery code, so a stolen access token cannot do it.")
    @ApiResponse(responseCode = "204", description = "Turned off")
    @ApiResponse(responseCode = "400", description = "Wrong password or code (VALIDATION_FAILED)")
    @ApiResponse(responseCode = "409", description = "It is not on (CONFLICT)")
    public ResponseEntity<Void> disable(@Valid @RequestBody TwoStepProtectedRequest request, Authentication authentication) {
        twoStep.disable(userId(authentication), request.currentPassword(), request.code());
        return ResponseEntity.noContent().cacheControl(NO_STORE).build();
    }

    @PostMapping("/recovery-codes")
    @Operation(
            summary = "Make new recovery codes",
            description = "Needs the password and a current code or recovery code. The old recovery codes stop working. The new ones are shown once.")
    @ApiResponse(responseCode = "400", description = "Wrong password or code (VALIDATION_FAILED)")
    @ApiResponse(responseCode = "409", description = "Two-step sign-in is not on (CONFLICT)")
    public ResponseEntity<RecoveryCodesResponse> recoveryCodes(@Valid @RequestBody TwoStepProtectedRequest request, Authentication authentication) {
        return ResponseEntity.ok().cacheControl(NO_STORE)
                .body(new RecoveryCodesResponse(twoStep.regenerateRecoveryCodes(userId(authentication), request.currentPassword(), request.code())));
    }

    /** Deny-by-default security guarantees a verified access token here; its subject is the account's id. */
    private static UUID userId(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }
}
