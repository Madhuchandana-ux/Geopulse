CREATE TABLE provider_location_history (
    id UUID PRIMARY KEY,
    provider_id UUID NOT NULL REFERENCES provider_profiles(id) ON DELETE CASCADE,
    booking_id UUID REFERENCES bookings(id) ON DELETE SET NULL,
    latitude DOUBLE PRECISION NOT NULL CHECK (latitude BETWEEN -90 AND 90),
    longitude DOUBLE PRECISION NOT NULL CHECK (longitude BETWEEN -180 AND 180),
    geohash VARCHAR(12) NOT NULL,
    heading REAL,
    speed_kmh REAL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_plh_provider_time ON provider_location_history (provider_id, recorded_at DESC);
CREATE INDEX idx_plh_booking_time ON provider_location_history (booking_id, recorded_at ASC);
