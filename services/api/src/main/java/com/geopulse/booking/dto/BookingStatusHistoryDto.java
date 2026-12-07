package com.geopulse.booking.dto;

import com.geopulse.booking.entity.BookingStatus;
import java.time.Instant;
import java.util.UUID;

public record BookingStatusHistoryDto(
    UUID id,
    UUID bookingId,
    BookingStatus fromStatus,
    BookingStatus toStatus,
    UUID changedByUserId,
    String reason,
    Instant createdAt
) {}
