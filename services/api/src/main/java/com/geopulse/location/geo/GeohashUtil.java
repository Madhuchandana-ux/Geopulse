package com.geopulse.location.geo;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Pure Base32 Geohash encoder, decoder, precision selector, and 9-cell neighbor expansion utility.
 */
public final class GeohashUtil {

    private static final String BASE32 = "0123456789bcdefghjkmnpqrstuvwxyz";
    private static final int[] BASE32_LOOKUP = new int[128];

    static {
        for (int i = 0; i < BASE32_LOOKUP.length; i++) {
            BASE32_LOOKUP[i] = -1;
        }
        for (int i = 0; i < BASE32.length(); i++) {
            BASE32_LOOKUP[BASE32.charAt(i)] = i;
        }
    }

    public record BoundingBox(double minLat, double maxLat, double minLon, double maxLon) {
        public double centerLat() {
            return (minLat + maxLat) / 2.0;
        }

        public double centerLon() {
            return (minLon + maxLon) / 2.0;
        }

        public double latSpan() {
            return maxLat - minLat;
        }

        public double lonSpan() {
            return maxLon - minLon;
        }
    }

    private GeohashUtil() {}

    public static int selectPrecisionForRadiusKm(double radiusKm) {
        if (radiusKm <= 0.0 || Double.isNaN(radiusKm)) {
            throw new IllegalArgumentException("Search radius must be positive.");
        }
        if (radiusKm <= 1.0) {
            return 6;
        }
        if (radiusKm <= 5.0) {
            return 5;
        }
        return 4;
    }

    public static String encode(double latitude, double longitude, int precision) {
        GeoDistanceUtil.validateCoordinates(latitude, longitude);
        if (precision < 1 || precision > 12) {
            throw new IllegalArgumentException("Geohash precision must be between 1 and 12.");
        }

        double minLat = -90.0;
        double maxLat = 90.0;
        double minLon = -180.0;
        double maxLon = 180.0;

        boolean isEvenBit = true;
        int bit = 0;
        int ch = 0;
        StringBuilder hash = new StringBuilder(precision);

        while (hash.length() < precision) {
            if (isEvenBit) {
                double mid = (minLon + maxLon) / 2.0;
                if (longitude >= mid) {
                    ch = (ch << 1) | 1;
                    minLon = mid;
                } else {
                    ch = ch << 1;
                    maxLon = mid;
                }
            } else {
                double mid = (minLat + maxLat) / 2.0;
                if (latitude >= mid) {
                    ch = (ch << 1) | 1;
                    minLat = mid;
                } else {
                    ch = ch << 1;
                    maxLat = mid;
                }
            }
            isEvenBit = !isEvenBit;

            if (++bit == 5) {
                hash.append(BASE32.charAt(ch));
                bit = 0;
                ch = 0;
            }
        }
        return hash.toString();
    }

    public static BoundingBox decodeBounds(String geohash) {
        if (geohash == null || geohash.isBlank()) {
            throw new IllegalArgumentException("Geohash must not be blank.");
        }
        double minLat = -90.0;
        double maxLat = 90.0;
        double minLon = -180.0;
        double maxLon = 180.0;
        boolean isEvenBit = true;

        for (int i = 0; i < geohash.length(); i++) {
            char c = geohash.charAt(i);
            int cd = (c < BASE32_LOOKUP.length) ? BASE32_LOOKUP[c] : -1;
            if (cd < 0) {
                throw new IllegalArgumentException("Invalid geohash character: " + c);
            }
            for (int mask = 16; mask > 0; mask >>= 1) {
                if (isEvenBit) {
                    double mid = (minLon + maxLon) / 2.0;
                    if ((cd & mask) != 0) {
                        minLon = mid;
                    } else {
                        maxLon = mid;
                    }
                } else {
                    double mid = (minLat + maxLat) / 2.0;
                    if ((cd & mask) != 0) {
                        minLat = mid;
                    } else {
                        maxLat = mid;
                    }
                }
                isEvenBit = !isEvenBit;
            }
        }
        return new BoundingBox(minLat, maxLat, minLon, maxLon);
    }

    /**
     * Returns the center Geohash cell plus up to 8 surrounding neighbor cells (deduplicated).
     * Wraps across the antimeridian (+/-180 deg) and omits cells beyond +/-90 deg poles.
     */
    public static List<String> centerAndNeighbors(String geohash) {
        BoundingBox box = decodeBounds(geohash);
        int precision = geohash.length();
        double centerLat = box.centerLat();
        double centerLon = box.centerLon();
        double dLatStep = box.latSpan();
        double dLonStep = box.lonSpan();

        Set<String> cells = new LinkedHashSet<>();
        cells.add(geohash);

        for (int latOffset = -1; latOffset <= 1; latOffset++) {
            double sampleLat = centerLat + (latOffset * dLatStep);
            if (sampleLat > 90.0 || sampleLat < -90.0) {
                continue;
            }
            for (int lonOffset = -1; lonOffset <= 1; lonOffset++) {
                if (latOffset == 0 && lonOffset == 0) {
                    continue;
                }
                double sampleLon = wrapLongitude(centerLon + (lonOffset * dLonStep));
                cells.add(encode(sampleLat, sampleLon, precision));
            }
        }
        return new ArrayList<>(cells);
    }

    public static List<String> searchCells(double latitude, double longitude, double radiusKm) {
        int precision = selectPrecisionForRadiusKm(radiusKm);
        String center = encode(latitude, longitude, precision);
        return centerAndNeighbors(center);
    }

    private static double wrapLongitude(double lon) {
        double wrapped = lon;
        while (wrapped > 180.0) {
            wrapped -= 360.0;
        }
        while (wrapped < -180.0) {
            wrapped += 360.0;
        }
        return wrapped;
    }
}
