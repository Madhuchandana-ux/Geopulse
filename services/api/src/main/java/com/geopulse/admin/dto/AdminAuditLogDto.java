package com.geopulse.admin.dto;

import java.time.Instant;
import java.util.UUID;

public record AdminAuditLogDto(
    UUID id,
    UUID actorUserId,
    String action,
    String targetType,
    UUID targetId,
    String details,
    String traceId,
    Instant createdAt
) {}
