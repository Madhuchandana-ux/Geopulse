package com.geopulse.location.geo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class GeohashUtilTest {

    @Test
    void encodeShouldMatchKnownReferenceHashes() {
        assertThat(GeohashUtil.encode(37.7749, -122.4194, 5)).isEqualTo("9q8yy");
        String bengaluru = GeohashUtil.encode(12.9716, 77.5946, 5);
        assertThat(bengaluru).isEqualTo("tdr1v");
        GeohashUtil.BoundingBox box = GeohashUtil.decodeBounds(bengaluru);
        assertThat(12.9716).isBetween(box.minLat(), box.maxLat());
        assertThat(77.5946).isBetween(box.minLon(), box.maxLon());
    }

    @Test
    void selectPrecisionShouldScaleWithRadius() {
        assertThat(GeohashUtil.selectPrecisionForRadiusKm(0.8)).isEqualTo(6);
        assertThat(GeohashUtil.selectPrecisionForRadiusKm(1.0)).isEqualTo(6);
        assertThat(GeohashUtil.selectPrecisionForRadiusKm(5.0)).isEqualTo(5);
        assertThat(GeohashUtil.selectPrecisionForRadiusKm(15.0)).isEqualTo(4);
        assertThatThrownBy(() -> GeohashUtil.selectPrecisionForRadiusKm(0.0))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void centerAndNeighborsShouldReturnNineUniqueCellsAndBridgeBoundaries() {
        String center = GeohashUtil.encode(12.9716, 77.5946, 5);
        GeohashUtil.BoundingBox box = GeohashUtil.decodeBounds(center);

        // Point just outside the eastern edge of the cell (~100m across boundary)
        double eastLat = box.centerLat();
        double eastLon = box.maxLon() + 0.001;
        String eastCell = GeohashUtil.encode(eastLat, eastLon, 5);

        assertThat(eastCell).isNotEqualTo(center);
        List<String> grid = GeohashUtil.centerAndNeighbors(center);
        assertThat(grid).hasSize(9);
        assertThat(grid).doesNotHaveDuplicates();
        assertThat(grid).contains(center, eastCell);
    }

    @Test
    void centerAndNeighborsShouldWrapAcrossAntimeridian() {
        String nearDateLineEast = GeohashUtil.encode(0.0, 179.99, 5);
        String acrossDateLineWest = GeohashUtil.encode(0.0, -179.99, 5);

        List<String> grid = GeohashUtil.centerAndNeighbors(nearDateLineEast);
        assertThat(grid).hasSize(9);
        assertThat(grid).contains(acrossDateLineWest);
    }

    @Test
    void centerAndNeighborsShouldHandlePolarEdgeCasesSafely() {
        String northPole = GeohashUtil.encode(89.999, 10.0, 5);
        String southPole = GeohashUtil.encode(-89.999, 10.0, 5);

        List<String> northGrid = GeohashUtil.centerAndNeighbors(northPole);
        List<String> southGrid = GeohashUtil.centerAndNeighbors(southPole);

        assertThat(northGrid).isNotEmpty();
        assertThat(northGrid.size()).isLessThanOrEqualTo(6);
        assertThat(southGrid).isNotEmpty();
        assertThat(southGrid.size()).isLessThanOrEqualTo(6);
    }
}
