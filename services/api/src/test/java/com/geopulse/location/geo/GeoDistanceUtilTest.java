package com.geopulse.location.geo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class GeoDistanceUtilTest {

    @Test
    void haversineShouldReturnZeroForIdenticalCoordinates() {
        double dist = GeoDistanceUtil.haversineKm(12.9716, 77.5946, 12.9716, 77.5946);
        assertThat(dist).isCloseTo(0.0, within(0.0001));
    }

    @Test
    void haversineShouldMatchKnownGreatCircleDistance() {
        // Approximate distance between Bengaluru (12.9716, 77.5946) and Chennai (13.0827, 80.2707) ~ 290 km
        double dist = GeoDistanceUtil.haversineKm(12.9716, 77.5946, 13.0827, 80.2707);
        assertThat(dist).isBetween(285.0, 295.0);
    }

    @Test
    void validateCoordinatesShouldRejectOutOfRangeOrNan() {
        assertThatThrownBy(() -> GeoDistanceUtil.validateCoordinates(90.1, 0.0))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> GeoDistanceUtil.validateCoordinates(-90.1, 0.0))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> GeoDistanceUtil.validateCoordinates(0.0, 180.1))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> GeoDistanceUtil.validateCoordinates(0.0, -180.1))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> GeoDistanceUtil.validateCoordinates(Double.NaN, 0.0))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
