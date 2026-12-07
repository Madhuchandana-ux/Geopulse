package com.geopulse.identity.dto;

public record AuthResponse(
    String accessToken,
    long expiresInSeconds,
    UserSummaryDto user
) {}
