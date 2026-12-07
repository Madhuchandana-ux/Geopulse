package com.geopulse.booking.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public record CreateBookingRequest(
    @NotNull UUID providerId,
    @NotNull UUID categoryId,
    @NotBlank @Size(min = 3, max = 500) String serviceAddress,
    @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") Double serviceLatitude,
    @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") Double serviceLongitude,
    @Size(max = 2000) String customerNotes,
    Instant scheduledAt
) {}
