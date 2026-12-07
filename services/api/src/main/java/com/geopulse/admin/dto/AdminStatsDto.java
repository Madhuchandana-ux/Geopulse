package com.geopulse.admin.dto;

public record AdminStatsDto(
    long totalUsers,
    long customerCount,
    long providerCount,
    long adminCount,
    long pendingProviders,
    long verifiedProviders,
    long totalBookings
) {}
