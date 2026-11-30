package com.resalemarket.user.dto;

import com.resalemarket.user.entity.UserStatus;
import java.util.UUID;

/** Who somebody is, for an administrator's list of listings or reports: a name and an address, whatever the account's standing. */
public record AdminUserSummary(UUID id, String displayName, String email, UserStatus status) {
}
