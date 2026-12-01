package com.resalemarket.admin;

import com.resalemarket.auth.twostep.TwoStepRequiredException;
import com.resalemarket.auth.twostep.TwoStepService;
import com.resalemarket.common.exception.ForbiddenException;
import com.resalemarket.user.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Checks, on every request to the administration area, that the caller is an administrator <em>now</em>. The access token says what
 * the account was when the token was issued, up to 15 minutes ago; without this check a person whose administrator role was just
 * removed would keep the whole administration area until their token expired.
 *
 * <p>When the operator requires it ({@code app.auth.two-step.require-for-admins}), an administrator who has not turned on two-step sign-in is turned
 * away here too, with the code {@code TWO_STEP_REQUIRED}, so the stolen password of an administrator is not enough for the whole area.
 *
 * <p>It runs after the security filter, which has already turned away everybody whose token does not carry the role, so it costs one
 * small indexed query per administrator request (administrators are few and their traffic is tiny).
 */
@Component
class AdminAccessInterceptor implements HandlerInterceptor {

    private final UserService users;
    private final TwoStepService twoStep;

    AdminAccessInterceptor(UserService users, TwoStepService twoStep) {
        this.users = users;
        this.twoStep = twoStep;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return true;   // the security filter decides; there is nothing to re-check for a caller it did not let through
        }
        UUID id;
        try {
            id = UUID.fromString(authentication.getName());
        } catch (IllegalArgumentException ex) {
            throw new ForbiddenException("You do not have access to this area.");
        }
        if (!users.isAdministrator(id)) {
            throw new ForbiddenException("You are no longer an administrator.");
        }
        if (twoStep.mustSetUpBeforeAdministering(id)) {
            throw new TwoStepRequiredException();
        }
        return true;
    }
}
