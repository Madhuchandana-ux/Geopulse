package com.geopulse.common.outbox;

public enum OutboxEventStatus {
    PENDING,
    RETRY,
    PUBLISHED,
    FAILED
}
