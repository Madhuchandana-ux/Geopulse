package com.geopulse.booking.dto;

import com.geopulse.booking.entity.BookingStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateBookingStatusRequest(
    @NotNull BookingStatus status,
    @Size(max = 500) String reason
) {}
