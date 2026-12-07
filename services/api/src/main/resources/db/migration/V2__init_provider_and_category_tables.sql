CREATE TABLE service_categories (
    id UUID PRIMARY KEY,
    slug VARCHAR(64) NOT NULL,
    name VARCHAR(100) NOT NULL,
    description TEXT,
    base_price_hint NUMERIC(12, 2),
    currency CHAR(3) NOT NULL DEFAULT 'USD',
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_service_categories_slug UNIQUE (slug)
);

CREATE TABLE provider_profiles (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    display_name VARCHAR(120) NOT NULL,
    bio TEXT,
    verification_status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (verification_status IN ('PENDING', 'VERIFIED', 'REJECTED', 'SUSPENDED')),
    availability_status VARCHAR(20) NOT NULL DEFAULT 'OFFLINE'
        CHECK (availability_status IN ('OFFLINE', 'ONLINE', 'BUSY')),
    service_radius_km NUMERIC(5, 2) NOT NULL DEFAULT 10.00
        CHECK (service_radius_km > 0 AND service_radius_km <= 100),
    active_latitude DOUBLE PRECISION
        CHECK (active_latitude IS NULL OR (active_latitude BETWEEN -90 AND 90)),
    active_longitude DOUBLE PRECISION
        CHECK (active_longitude IS NULL OR (active_longitude BETWEEN -180 AND 180)),
    active_geohash VARCHAR(12),
    location_updated_at TIMESTAMPTZ,
    rating_avg NUMERIC(3, 2) NOT NULL DEFAULT 0.00,
    rating_count INTEGER NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_provider_profiles_user_id UNIQUE (user_id)
);

CREATE INDEX idx_provider_discovery
    ON provider_profiles (availability_status, verification_status, active_geohash text_pattern_ops)
    WHERE availability_status = 'ONLINE' AND verification_status = 'VERIFIED';

CREATE TABLE provider_services (
    id UUID PRIMARY KEY,
    provider_id UUID NOT NULL REFERENCES provider_profiles(id) ON DELETE CASCADE,
    category_id UUID NOT NULL REFERENCES service_categories(id) ON DELETE RESTRICT,
    base_rate NUMERIC(12, 2) NOT NULL CHECK (base_rate >= 0),
    currency CHAR(3) NOT NULL DEFAULT 'USD',
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_provider_services_provider_category UNIQUE (provider_id, category_id)
);

CREATE INDEX idx_provider_services_cat
    ON provider_services (category_id, provider_id)
    WHERE is_active = TRUE;
