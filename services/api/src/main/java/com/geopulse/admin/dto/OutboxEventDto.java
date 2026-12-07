package com.geopulse.admin.dto;

import com.geopulse.common.outbox.OutboxEventStatus;
import java.time.Instant;
import java.util.UUID;

public record OutboxEventDto(
    UUID id,
    String aggregateType,
    UUID aggregateId,
    String eventType,
    String topic,
    String partitionKey,
    OutboxEventStatus status,
    int retryCount,
    Instant nextRetryAt,
    String lastError,
    Instant publishedAt,
    Instant createdAt
) {}
