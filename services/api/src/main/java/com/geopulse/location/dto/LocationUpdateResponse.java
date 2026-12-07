package com.geopulse.location.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record LocationUpdateResponse(
    UUID providerId,
    double latitude,
    double longitude,
    String geohash,
    Instant recordedAt,
    boolean checkpointPersisted,
    List<UUID> broadcastBookingIds
) {}
