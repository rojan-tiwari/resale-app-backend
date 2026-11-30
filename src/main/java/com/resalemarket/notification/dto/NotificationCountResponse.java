package com.resalemarket.notification.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "How many notifications the signed-in member has not read: the number on the bell")
public record NotificationCountResponse(long unread) {
}
