package com.geopulse.booking.dto;

import jakarta.validation.constraints.Size;

public record BookingActionReasonRequest(
    @Size(max = 500) String reason
) {}
