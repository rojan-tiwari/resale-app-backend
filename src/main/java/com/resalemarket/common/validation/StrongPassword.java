package com.resalemarket.common.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A <em>new</em> password that meets {@link PasswordPolicy}: long enough and not a well-known or trivial one. {@code null} is
 * valid (combine with {@code @NotBlank}). The checks that need to know the person (their e-mail address and name) and the
 * check against leaked passwords are made by the service, which has that knowledge.
 *
 * <p>Never put it on a password that is only being <em>checked</em>, such as the one in a login or the current password of a
 * change: an account created under the old, shorter rule must still be able to sign in.
 */
@Documented
@Constraint(validatedBy = StrongPasswordValidator.class)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.ANNOTATION_TYPE, ElementType.TYPE_USE})
@Retention(RetentionPolicy.RUNTIME)
public @interface StrongPassword {

    String message() default "is not strong enough";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
