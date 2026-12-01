package com.resalemarket.common.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.List;
import java.util.Optional;

public class StrongPasswordValidator implements ConstraintValidator<StrongPassword, CharSequence> {

    @Override
    public boolean isValid(CharSequence value, ConstraintValidatorContext context) {
        if (value == null) {
            return true;
        }
        Optional<String> violation = PasswordPolicy.violation(value.toString(), List.of());
        if (violation.isEmpty()) {
            return true;
        }
        context.disableDefaultConstraintViolation();
        // The text is fixed by the policy (it contains no braces or ${...}), so it is safe as a message template.
        context.buildConstraintViolationWithTemplate(violation.get()).addConstraintViolation();
        return false;
    }
}
