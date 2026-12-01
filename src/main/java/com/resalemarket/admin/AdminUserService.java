package com.resalemarket.admin;

import com.resalemarket.admin.dto.AdminUserResponse;
import com.resalemarket.audit.AuditAction;
import com.resalemarket.audit.AuditLogService;
import com.resalemarket.audit.AuditTarget;
import com.resalemarket.auth.RefreshTokenService;
import com.resalemarket.auth.twostep.TwoStepService;
import com.resalemarket.auth.entity.RevocationReason;
import com.resalemarket.common.exception.BusinessRuleException;
import com.resalemarket.common.exception.ConflictException;
import com.resalemarket.common.response.PageResponse;
import com.resalemarket.listing.ListingService;
import com.resalemarket.listing.dto.SellerListingCounts;
import com.resalemarket.user.AdminUserCriteria;
import com.resalemarket.user.UserService;
import com.resalemarket.user.dto.AdminUserView;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * User management for administrators: look accounts up, suspend and reactivate them. The rules (who may be suspended) belong to the
 * {@code user} module; this service adds what other modules own: ending the person's sessions, counting their listings, and writing
 * the audit record. A suspension, the end of the sessions and the record are one transaction.
 */
@Service
@Transactional(readOnly = true)
public class AdminUserService {

    private static final SellerListingCounts NONE = new SellerListingCounts(0, 0);

    private final UserService userService;
    private final ListingService listingService;
    private final RefreshTokenService refreshTokens;
    private final AuditLogService auditLog;
    private final TwoStepService twoStep;

    public AdminUserService(
            UserService userService, ListingService listingService, RefreshTokenService refreshTokens, AuditLogService auditLog, TwoStepService twoStep) {
        this.userService = userService;
        this.listingService = listingService;
        this.refreshTokens = refreshTokens;
        this.auditLog = auditLog;
        this.twoStep = twoStep;
    }

    public PageResponse<AdminUserResponse> search(AdminUserCriteria criteria, Pageable pageable) {
        PageResponse<AdminUserView> found = userService.searchForAdmin(criteria, pageable);
        Map<UUID, SellerListingCounts> counts = listingService.sellerCounts(found.content().stream().map(AdminUserView::id).toList());
        Set<UUID> withTwoStep = twoStep.enabledAmong(found.content().stream().map(AdminUserView::id).toList());
        List<AdminUserResponse> rows = found.content().stream()
                .map(user -> AdminUserResponse.of(user, counts.getOrDefault(user.id(), NONE), withTwoStep.contains(user.id())))
                .toList();
        return PageResponse.from(new PageImpl<>(rows, pageable, found.totalElements()));
    }

    public AdminUserResponse get(UUID id) {
        return withCounts(userService.getForAdmin(id));
    }

    @Transactional
    public AdminUserResponse suspend(UUID actorId, UUID id, String reason) {
        AdminUserView suspended = userService.suspend(actorId, id, reason);
        // The person's open sessions end now; their access token still works for up to 15 minutes, but every write re-checks the account.
        int sessions = refreshTokens.revokeAll(id, RevocationReason.ADMIN);
        auditLog.record(actorId, AuditAction.USER_SUSPENDED, AuditTarget.USER, id, Map.of("reason", suspended.suspensionReason(), "sessionsEnded", sessions));
        return withCounts(suspended);
    }

    @Transactional
    public AdminUserResponse reactivate(UUID actorId, UUID id) {
        AdminUserView reactivated = userService.reactivate(actorId, id);
        auditLog.record(actorId, AuditAction.USER_REACTIVATED, AuditTarget.USER, id, Map.of());
        return withCounts(reactivated);
    }

    @Transactional
    public AdminUserResponse grantAdministrator(UUID actorId, UUID id) {
        AdminUserView granted = userService.grantAdministrator(actorId, id);
        auditLog.record(actorId, AuditAction.USER_ADMIN_GRANTED, AuditTarget.USER, id, Map.of());
        return withCounts(granted);
    }

    /**
     * No sessions are ended: the person stays signed in as an ordinary member, and the administration area refuses their old token on the
     * very next request because it reads the role afresh ({@link AdminAccessInterceptor}).
     */
    @Transactional
    public AdminUserResponse revokeAdministrator(UUID actorId, UUID id) {
        AdminUserView revoked = userService.revokeAdministrator(actorId, id);
        auditLog.record(actorId, AuditAction.USER_ADMIN_REVOKED, AuditTarget.USER, id, Map.of());
        return withCounts(revoked);
    }

    /**
     * Removes the two-step sign-in of an account whose owner has lost both the phone and the recovery codes (they sign in with the password alone
     * and set it up again). Not for oneself: that is done in the account settings, with the password and a code.
     */
    @Transactional
    public AdminUserResponse resetTwoStep(UUID actorId, UUID id) {
        if (actorId.equals(id)) {
            throw new BusinessRuleException("Turn off your own two-step sign-in in your account settings.");
        }
        AdminUserView target = userService.getForAdmin(id);
        if (!twoStep.reset(id)) {
            throw new ConflictException("This account does not use two-step sign-in.");
        }
        auditLog.record(actorId, AuditAction.USER_TWO_STEP_RESET, AuditTarget.USER, id, Map.of());
        return withCounts(target);
    }

    private AdminUserResponse withCounts(AdminUserView user) {
        return AdminUserResponse.of(user, listingService.sellerCounts(List.of(user.id())).getOrDefault(user.id(), NONE), twoStep.isEnabled(user.id()));
    }
}
