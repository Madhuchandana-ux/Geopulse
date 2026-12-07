package com.geopulse.provider.dto;

import com.geopulse.provider.entity.AvailabilityStatus;
import com.geopulse.provider.entity.VerificationStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ProviderProfileResponse(
    UUID id,
    UUID userId,
    String displayName,
    String bio,
    VerificationStatus verificationStatus,
    AvailabilityStatus availabilityStatus,
    BigDecimal serviceRadiusKm,
    Double activeLatitude,
    Double activeLongitude,
    String activeGeohash,
    Instant locationUpdatedAt,
    BigDecimal ratingAvg,
    int ratingCount,
    List<ProviderServiceDto> services,
    Instant createdAt
) {}
