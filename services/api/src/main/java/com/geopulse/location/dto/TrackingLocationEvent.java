package com.geopulse.location.dto;

import java.time.Instant;
import java.util.UUID;

public record TrackingLocationEvent(
    UUID bookingId,
    UUID providerId,
    double latitude,
    double longitude,
    Double accuracy,
    Float heading,
    Float speedKmh,
    Instant recordedAt
) {}
