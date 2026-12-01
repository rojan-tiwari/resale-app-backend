package com.resalemarket.auth;

import com.resalemarket.common.exception.FieldValidationException;
import com.resalemarket.common.validation.PasswordPolicy;
import java.util.Arrays;
import org.springframework.stereotype.Component;

/**
 * Everything that is checked about a new password and needs more than the password itself: that it does not contain the person's
 * own e-mail address or name, and (when the operator has switched it on) that it is not in a published data breach. The rules that
 * need nothing else are in {@link PasswordPolicy} and run as request validation, so a plain "too short" never reaches this class.
 *
 * <p>Used for registration, changing the password and resetting it. Never for signing in: an existing password is only compared.
 */
@Component
public class PasswordScreening {

    static final String BREACHED = "has appeared in a published data breach; choose a different one";

    private final BreachedPasswordChecker breaches;

    public PasswordScreening(BreachedPasswordChecker breaches) {
        this.breaches = breaches;
    }

    /**
     * @param field         the request field the problem is reported on
     * @param personalWords the person's e-mail address, display name and the like
     * @throws FieldValidationException if the password breaks a rule or is known from a breach
     */
    public void require(String field, String password, String... personalWords) {
        PasswordPolicy.violation(password, Arrays.asList(personalWords)).ifPresent(message -> {
            throw new FieldValidationException(field, message);
        });
        if (breaches.isBreached(password)) {
            throw new FieldValidationException(field, BREACHED);
        }
    }
}
