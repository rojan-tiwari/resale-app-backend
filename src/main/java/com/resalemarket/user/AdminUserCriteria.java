package com.resalemarket.user;

import com.resalemarket.user.entity.UserStatus;

/**
 * What an administrator may narrow the list of accounts by; every part is optional.
 *
 * @param query  part of an e-mail address or a name, or the whole id of an account
 * @param status only accounts in this standing
 * @param role   only administrators, or only accounts that are not
 */
public record AdminUserCriteria(String query, UserStatus status, AdminRoleFilter role) {

    public AdminUserCriteria {
        query = query == null || query.isBlank() ? null : query.strip();
    }

    /** Whether the account holds the administrator role. */
    public enum AdminRoleFilter {
        ADMINISTRATORS,
        MEMBERS_ONLY
    }
}
