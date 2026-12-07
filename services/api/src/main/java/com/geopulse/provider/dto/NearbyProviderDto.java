package com.geopulse.provider.dto;

import com.geopulse.provider.entity.AvailabilityStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record NearbyProviderDto(
    UUID providerId,
    String displayName,
    String bio,
    BigDecimal ratingAvg,
    int ratingCount,
    double distanceKm,
    double latitude,
    double longitude,
    AvailabilityStatus availabilityStatus,
    ServiceOfferDto service,
    Instant lastLocationUpdatedAt
) {
    public record ServiceOfferDto(
        UUID categoryId,
        String categoryName,
        BigDecimal baseRate,
        String currency
    ) {}
}
