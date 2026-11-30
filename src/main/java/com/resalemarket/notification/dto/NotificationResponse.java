package com.resalemarket.notification.dto;

import com.resalemarket.notification.entity.NotificationReference;
import com.resalemarket.notification.entity.NotificationType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

@Schema(description = "One notification of the signed-in member")
public record NotificationResponse(
        UUID id,
        NotificationType type,
        @Schema(example = "Your ad was approved") String title,
        @Schema(nullable = true, example = "\"iPhone 13\" is now live.") String body,
        @Schema(description = "What it is about; the web app links to it", nullable = true) NotificationReference referenceType,
        @Schema(nullable = true) UUID referenceId,
        @Schema(description = "The member has opened or marked it") boolean read,
        @Schema(description = "UTC", nullable = true) Instant readAt,
        @Schema(description = "UTC") Instant createdAt) {
}
