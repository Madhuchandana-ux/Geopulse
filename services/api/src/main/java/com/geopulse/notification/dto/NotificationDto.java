package com.geopulse.notification.dto;

import java.time.Instant;
import java.util.UUID;

public record NotificationDto(
    UUID id,
    UUID bookingId,
    String type,
    String title,
    String body,
    boolean read,
    Instant readAt,
    Instant createdAt
) {}
