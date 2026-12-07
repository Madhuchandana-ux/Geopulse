package com.geopulse.admin.dto;

import java.util.Map;

public record AdminAnalyticsOverviewDto(
    long totalUsers,
    long customerCount,
    long providerCount,
    long adminCount,
    long pendingProviders,
    long verifiedProviders,
    long onlineVerifiedProviders,
    long totalBookings,
    Map<String, Long> bookingsByStatus,
    double completionRatePercent,
    double cancellationRatePercent,
    long pendingOutboxEvents,
    long failedOutboxEvents
) {}
