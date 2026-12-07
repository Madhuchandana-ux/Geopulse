# GeoPulse — Entity-Relationship Diagram

> **Companion to:** [DATABASE.md](../DATABASE.md)  
> **Scope:** Visual ER Model, Domain Boundaries, and Referential Integrity Rules

---

## 1. Complete Entity-Relationship Diagram

```mermaid
erDiagram
    USERS ||--o{ REFRESH_TOKENS : "has"
    USERS ||--o| PROVIDER_PROFILES : "has profile (if PROVIDER)"
    USERS ||--o{ BOOKINGS : "requests (as CUSTOMER)"
    USERS ||--o{ BOOKINGS : "cancels (optional)"
    USERS ||--o{ BOOKING_STATUS_HISTORY : "transitions"
    USERS ||--o{ NOTIFICATIONS : "receives"
    USERS ||--o{ IDEMPOTENCY_KEYS : "scopes"
    USERS ||--o{ ADMIN_AUDIT_LOGS : "performs (as ADMIN)"

    PROVIDER_PROFILES ||--o{ PROVIDER_SERVICES : "offers"
    SERVICE_CATEGORIES ||--o{ PROVIDER_SERVICES : "categorizes"
    PROVIDER_PROFILES ||--o{ BOOKINGS : "assigned to"
    SERVICE_CATEGORIES ||--o{ BOOKINGS : "classified under"
    PROVIDER_PROFILES ||--o{ PROVIDER_LOCATION_HISTORY : "records"

    BOOKINGS ||--o{ BOOKING_STATUS_HISTORY : "tracks"
    BOOKINGS ||--o{ PROVIDER_LOCATION_HISTORY : "associates (optional)"
    BOOKINGS ||--o{ NOTIFICATIONS : "triggers (optional)"

    USERS {
        uuid id PK
        varchar email UK
        varchar password_hash
        varchar full_name
        varchar phone_number
        varchar role
        varchar status
        timestamptz created_at
        timestamptz updated_at
    }

    REFRESH_TOKENS {
        uuid id PK
        uuid user_id FK
        varchar token_hash UK
        uuid family_id
        timestamptz expires_at
        timestamptz revoked_at
        uuid replaced_by_token_id FK
        timestamptz created_at
    }

    SERVICE_CATEGORIES {
        uuid id PK
        varchar slug UK
        varchar name
        text description
        numeric base_price_hint
        char currency
        boolean is_active
        timestamptz created_at
        timestamptz updated_at
    }

    PROVIDER_PROFILES {
        uuid id PK
        uuid user_id UK,FK
        varchar display_name
        text bio
        varchar verification_status
        varchar availability_status
        numeric service_radius_km
        double active_latitude
        double active_longitude
        varchar active_geohash
        timestamptz location_updated_at
        numeric rating_avg
        integer rating_count
        bigint version
        timestamptz created_at
        timestamptz updated_at
    }

    PROVIDER_SERVICES {
        uuid id PK
        uuid provider_id FK
        uuid category_id FK
        numeric base_rate
        char currency
        boolean is_active
        timestamptz created_at
        timestamptz updated_at
    }

    BOOKINGS {
        uuid id PK
        varchar reference_code UK
        uuid customer_id FK
        uuid provider_id FK
        uuid category_id FK
        varchar status
        varchar service_address
        double service_latitude
        double service_longitude
        varchar service_geohash
        text customer_notes
        numeric quoted_amount
        char currency
        timestamptz scheduled_at
        timestamptz accepted_at
        timestamptz started_at
        timestamptz completed_at
        timestamptz cancelled_at
        uuid cancelled_by FK
        varchar cancellation_reason
        bigint version
        timestamptz created_at
        timestamptz updated_at
    }

    BOOKING_STATUS_HISTORY {
        uuid id PK
        uuid booking_id FK
        varchar from_status
        varchar to_status
        uuid changed_by_user_id FK
        varchar reason
        timestamptz created_at
    }

    PROVIDER_LOCATION_HISTORY {
        uuid id PK
        uuid provider_id FK
        uuid booking_id FK
        double latitude
        double longitude
        varchar geohash
        real heading
        real speed_kmh
        timestamptz recorded_at
    }

    NOTIFICATIONS {
        uuid id PK
        uuid user_id FK
        uuid booking_id FK
        varchar type
        varchar title
        text body
        jsonb metadata
        boolean is_read
        timestamptz read_at
        timestamptz created_at
    }

    OUTBOX_EVENTS {
        uuid id PK
        varchar aggregate_type
        uuid aggregate_id
        varchar event_type
        varchar topic
        varchar partition_key
        jsonb payload
        jsonb headers
        varchar status
        integer retry_count
        timestamptz next_retry_at
        text last_error
        timestamptz published_at
        timestamptz created_at
    }

    PROCESSED_EVENTS {
        uuid event_id PK
        varchar consumer_group PK
        timestamptz processed_at
    }

    IDEMPOTENCY_KEYS {
        uuid id PK
        uuid user_id FK
        varchar request_path
        varchar idempotency_key
        varchar request_hash
        integer response_status
        jsonb response_body
        timestamptz created_at
        timestamptz expires_at
    }

    ADMIN_AUDIT_LOGS {
        uuid id PK
        uuid actor_user_id FK
        varchar action
        varchar target_type
        uuid target_id
        jsonb details
        varchar trace_id
        timestamptz created_at
    }
```

---

## 2. Relationship & Integrity Matrix

| Parent Entity | Child Entity | Cardinality | Delete Rule | Architectural Rationale |
| :--- | :--- | :--- | :--- | :--- |
| `USERS` | `REFRESH_TOKENS` | `1 : N` | `ON DELETE CASCADE` | Tokens have no meaning without the user account |
| `USERS` | `PROVIDER_PROFILES` | `1 : 0..1` | `ON DELETE RESTRICT` | Prevents accidental loss of provider history; deactivate user instead |
| `PROVIDER_PROFILES` | `PROVIDER_SERVICES` | `1 : N` | `ON DELETE CASCADE` | Service offerings belong strictly to provider profile |
| `SERVICE_CATEGORIES` | `PROVIDER_SERVICES` | `1 : N` | `ON DELETE RESTRICT` | Categories in use should be deactivated (`is_active = false`), not deleted |
| `USERS` | `BOOKINGS` (customer) | `1 : N` | `ON DELETE RESTRICT` | Historical bookings must remain intact for audit and analytics |
| `PROVIDER_PROFILES` | `BOOKINGS` | `1 : N` | `ON DELETE RESTRICT` | Protects financial/operational booking history |
| `BOOKINGS` | `BOOKING_STATUS_HISTORY` | `1 : N` | `ON DELETE CASCADE` | Child timeline owned exclusively by `BOOKINGS` |
| `PROVIDER_PROFILES` | `PROVIDER_LOCATION_HISTORY` | `1 : N` | `ON DELETE CASCADE` | Telemetry tied to provider lifecycle |
| `BOOKINGS` | `PROVIDER_LOCATION_HISTORY` | `1 : N` | `ON DELETE SET NULL` | Preserves location sample if reference changes |
| `USERS` | `NOTIFICATIONS` | `1 : N` | `ON DELETE CASCADE` | Inbox belongs to user |
| `USERS` | `ADMIN_AUDIT_LOGS` | `1 : N` | `ON DELETE RESTRICT` | Audit trail must remain immutable |
| `OUTBOX_EVENTS` / `PROCESSED_EVENTS` | *(Logical Aggregate)* | Decoupled | N/A | Intentionally no FKs so outbox/dedup tables remain independent of domain deletions |
