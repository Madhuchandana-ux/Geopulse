CREATE TABLE bookings (
    id UUID PRIMARY KEY,
    reference_code VARCHAR(20) NOT NULL,
    customer_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    provider_id UUID NOT NULL REFERENCES provider_profiles(id) ON DELETE RESTRICT,
    category_id UUID NOT NULL REFERENCES service_categories(id) ON DELETE RESTRICT,
    status VARCHAR(30) NOT NULL
        CHECK (status IN (
            'REQUESTED',
            'ACCEPTED',
            'REJECTED',
            'CANCELLED',
            'PROVIDER_EN_ROUTE',
            'IN_PROGRESS',
            'COMPLETED',
            'EXPIRED'
        )),
    service_address VARCHAR(500) NOT NULL,
    service_latitude DOUBLE PRECISION NOT NULL CHECK (service_latitude BETWEEN -90 AND 90),
    service_longitude DOUBLE PRECISION NOT NULL CHECK (service_longitude BETWEEN -180 AND 180),
    service_geohash VARCHAR(12) NOT NULL,
    customer_notes TEXT,
    quoted_amount NUMERIC(12, 2) NOT NULL CHECK (quoted_amount >= 0),
    currency CHAR(3) NOT NULL DEFAULT 'USD',
    scheduled_at TIMESTAMPTZ,
    accepted_at TIMESTAMPTZ,
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    cancelled_at TIMESTAMPTZ,
    cancelled_by UUID REFERENCES users(id),
    cancellation_reason VARCHAR(500),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_bookings_reference_code UNIQUE (reference_code)
);

CREATE INDEX idx_bookings_customer ON bookings (customer_id, created_at DESC);
CREATE INDEX idx_bookings_provider_status ON bookings (provider_id, status, created_at DESC);
CREATE INDEX idx_bookings_status_created ON bookings (status, created_at);

CREATE TABLE booking_status_history (
    id UUID PRIMARY KEY,
    booking_id UUID NOT NULL REFERENCES bookings(id) ON DELETE CASCADE,
    from_status VARCHAR(30),
    to_status VARCHAR(30) NOT NULL,
    changed_by_user_id UUID REFERENCES users(id),
    reason VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_bsh_booking ON booking_status_history (booking_id, created_at ASC);

CREATE TABLE idempotency_keys (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    request_path VARCHAR(255) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    response_status INTEGER NOT NULL,
    response_body JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_idempotency_keys_scope UNIQUE (user_id, request_path, idempotency_key)
);

CREATE INDEX idx_idem_expires ON idempotency_keys (expires_at);
