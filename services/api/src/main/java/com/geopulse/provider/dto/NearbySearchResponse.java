package com.geopulse.provider.dto;

import java.util.List;

public record NearbySearchResponse(
    SearchCenterDto searchCenter,
    double radiusKm,
    List<NearbyProviderDto> providers
) {
    public record SearchCenterDto(double lat, double lng, String geohash) {}
}
