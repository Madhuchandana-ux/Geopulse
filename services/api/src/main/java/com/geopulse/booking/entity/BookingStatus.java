package com.geopulse.booking.entity;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Booking lifecycle states aligned with Flyway V3 schema constraints.
 * {@code REQUESTED} represents the initial pending state awaiting provider acceptance.
 */
public enum BookingStatus {
    REQUESTED,
    ACCEPTED,
    REJECTED,
    PROVIDER_EN_ROUTE,
    IN_PROGRESS,
    COMPLETED,
    CANCELLED,
    EXPIRED;

    private static final Map<BookingStatus, Set<BookingStatus>> ALLOWED_TRANSITIONS =
        new EnumMap<>(BookingStatus.class);

    static {
        ALLOWED_TRANSITIONS.put(REQUESTED, EnumSet.of(ACCEPTED, REJECTED, CANCELLED, EXPIRED));
        ALLOWED_TRANSITIONS.put(ACCEPTED, EnumSet.of(PROVIDER_EN_ROUTE, IN_PROGRESS, CANCELLED));
        ALLOWED_TRANSITIONS.put(PROVIDER_EN_ROUTE, EnumSet.of(IN_PROGRESS, CANCELLED));
        ALLOWED_TRANSITIONS.put(IN_PROGRESS, EnumSet.of(COMPLETED));
        ALLOWED_TRANSITIONS.put(REJECTED, EnumSet.noneOf(BookingStatus.class));
        ALLOWED_TRANSITIONS.put(COMPLETED, EnumSet.noneOf(BookingStatus.class));
        ALLOWED_TRANSITIONS.put(CANCELLED, EnumSet.noneOf(BookingStatus.class));
        ALLOWED_TRANSITIONS.put(EXPIRED, EnumSet.noneOf(BookingStatus.class));
    }

    public boolean canTransitionTo(BookingStatus target) {
        if (target == null) {
            return false;
        }
        return ALLOWED_TRANSITIONS.getOrDefault(this, EnumSet.noneOf(BookingStatus.class)).contains(target);
    }

    public boolean isTerminal() {
        return ALLOWED_TRANSITIONS.getOrDefault(this, EnumSet.noneOf(BookingStatus.class)).isEmpty();
    }

    public boolean isTrackable() {
        return this == ACCEPTED || this == PROVIDER_EN_ROUTE || this == IN_PROGRESS;
    }

    /**
     * Parses a status filter parameter, accepting {@code PENDING} as an alias for {@link #REQUESTED}.
     */
    public static BookingStatus fromFilterParam(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim().toUpperCase(java.util.Locale.ROOT);
        if ("PENDING".equals(normalized)) {
            return REQUESTED;
        }
        try {
            return BookingStatus.valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid booking status filter: " + value);
        }
    }
}
