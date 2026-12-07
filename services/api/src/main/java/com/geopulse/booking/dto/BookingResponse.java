package com.geopulse.booking.dto;

import com.geopulse.booking.entity.BookingStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record BookingResponse(
    UUID id,
    String referenceCode,
    UUID customerId,
    UUID providerId,
    String providerDisplayName,
    UUID categoryId,
    String categoryName,
    BookingStatus status,
    String serviceAddress,
    double serviceLatitude,
    double serviceLongitude,
    String serviceGeohash,
    String customerNotes,
    BigDecimal quotedAmount,
    String currency,
    Instant scheduledAt,
    Instant acceptedAt,
    Instant startedAt,
    Instant completedAt,
    Instant cancelledAt,
    UUID cancelledBy,
    String cancellationReason,
    long version,
    Instant createdAt,
    Instant updatedAt
) {}
