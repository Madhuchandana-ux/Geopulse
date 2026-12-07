# GeoPulse — Detailed System Design

> **Companion to:** [ARCHITECTURE.md](../ARCHITECTURE.md)  
> **Scope:** Runtime Flows, Geohash Discovery Algorithm, Booking State Machine, Kafka Event Schemas, Redis Caching Strategy, WebSocket Messaging, Transaction & Error Handling

---

## 1. Geohash Discovery & Distance Filtering Algorithm

### 1.1 Why Geohash + Neighbor Expansion + Haversine

Geohash encodes a `(latitude, longitude)` pair into a hierarchical Base32 string where shared prefixes denote spatial proximity. However, **prefix matching on a single cell fails near cell boundaries**: two points 50 meters apart across a Geohash boundary can share zero or very short prefixes.

To eliminate boundary misses while keeping lookups fast, GeoPulse executes a **two-stage spatial filter**:

1. **Coarse Candidate Retrieval (9-Cell Geohash Lookup):** Compute the customer's Geohash cell at a precision matched to the requested search radius, compute its **8 adjacent neighbors** (N, NE, E, SE, S, SW, W, NW), and fetch candidate online providers whose `active_geohash` falls in any of the 9 cells.
2. **Exact Distance Filtering (Haversine Formula):** Compute exact great-circle distance $d$ in kilometers between the customer's coordinates and each candidate provider's latest coordinates, discard candidates exceeding `min(requestedRadiusKm, provider.serviceRadiusKm)`, filter stale location heartbeats, and sort by distance (or composite score).

### 1.2 Precision Selection Table

Geohash precision determines cell width and height (at the equator; longitudinal width shrinks by $\cos(\text{lat})$ toward the poles):

| Search Radius (`radiusKm`) | Selected Geohash Precision | Approximate Cell Dimensions (Equator) | 3x3 Grid Coverage |
| :--- | :--- | :--- | :--- |
| `<= 1.0 km` | Precision `6` | ~1.22 km x 0.61 km | ~3.6 km x 1.8 km |
| `> 1.0 km` and `<= 5.0 km` | Precision `5` | ~4.89 km x 4.89 km | ~14.7 km x 14.7 km |
| `> 5.0 km` and `<= 25.0 km` | Precision `4` | ~39.1 km x 19.5 km | ~117 km x 58.5 km |

> **Design Note:** Providers always store full-precision coordinates (`DOUBLE PRECISION` / `DECIMAL`) and a canonical **Precision-7** `active_geohash` (~153m x 153m). Prefix truncation (first 4, 5, or 6 characters) maps any Precision-7 Geohash cleanly to coarser buckets without recalculating hashes.

### 1.3 Discovery Flow Diagram

```mermaid
sequenceDiagram
    autonumber
    actor Customer
    participant API as ProviderDiscoveryController
    participant Service as DiscoveryService
    participant Redis as Redis (Hot Geo Index)
    participant PG as PostgreSQL

    Customer->>API: GET /api/v1/providers/nearby?lat=...&lng=...&radiusKm=5&categoryId=...
    API->>Service: findNearby(lat, lng, radiusKm, categoryId)
    Service->>Service: Validate bounds & select precision (e.g. 5)
    Service->>Service: Compute center Geohash + 8 neighbors (9 prefixes)

    Service->>Redis: Fetch online provider IDs in 9 geohash-category buckets
    alt Redis Hit & Healthy
        Redis-->>Service: Candidate providerIds + latest (lat, lng, updatedAt)
        Service->>Service: Filter stale heartbeats & hydrate cached profile summaries
        opt Cache miss for profile details
            Service->>PG: Batch load missing provider_profiles
            PG-->>Service: Profile records
            Service->>Redis: Populate profile cache (TTL)
        end
    else Redis Unavailable or Cold
        Redis-->>Service: Error / Empty
        Service->>PG: Query ONLINE verified providers matching category & geohash prefixes
        PG-->>Service: Candidate provider rows
    end

    Service->>Service: Compute exact Haversine distance per candidate
    Service->>Service: Filter distance <= min(radiusKm, provider.serviceRadiusKm)
    Service->>Service: Sort by distance ASC (tie-break rating DESC), apply limit
    Service-->>API: NearbyProviderPageResponse
    API-->>Customer: 200 OK
```

### 1.4 Haversine Calculation

For two coordinates $(\phi_1, \lambda_1)$ and $(\phi_2, \lambda_2)$ in radians and Earth mean radius $R = 6371.0\text{ km}$:

$$a = \sin^2\left(\frac{\Delta \phi}{2}\right) + \cos(\phi_1)\cos(\phi_2)\sin^2\left(\frac{\Delta \lambda}{2}\right)$$

$$d = 2R \cdot \operatorname{atan2}(\sqrt{a}, \sqrt{1 - a})$$

---

## 2. Booking Lifecycle & State Machine

### 2.1 State Diagram

```mermaid
stateDiagram-v2
    [*] --> REQUESTED: Customer creates booking (Idempotent)

    REQUESTED --> ACCEPTED: Provider accepts
    REQUESTED --> REJECTED: Provider rejects
    REQUESTED --> CANCELLED: Customer cancels
    REQUESTED --> EXPIRED: Timeout / No response

    ACCEPTED --> PROVIDER_EN_ROUTE: Provider starts travel
    ACCEPTED --> CANCELLED: Customer or Provider cancels

    PROVIDER_EN_ROUTE --> IN_PROGRESS: Provider arrives & starts job
    PROVIDER_EN_ROUTE --> CANCELLED: Customer or Provider cancels (with reason)

    IN_PROGRESS --> COMPLETED: Provider finishes job

    REJECTED --> [*]
    CANCELLED --> [*]
    EXPIRED --> [*]
    COMPLETED --> [*]
```

### 2.2 State Transition Rules & Concurrency Control

| Current State | Allowed Next States | Authorized Actor(s) | Side Effects |
| :--- | :--- | :--- | :--- |
| `REQUESTED` | `ACCEPTED`, `REJECTED` | Assigned `PROVIDER` | On `ACCEPTED`: optionally check provider concurrency rules; emit `booking.status_changed` |
| `REQUESTED` | `CANCELLED` | Owning `CUSTOMER`, `ADMIN` | Record `cancellation_reason`; emit `booking.status_changed` |
| `REQUESTED` | `EXPIRED` | System Scheduler | Automated expiration if unacknowledged beyond configurable threshold |
| `ACCEPTED` | `PROVIDER_EN_ROUTE`, `CANCELLED` | Assigned `PROVIDER` (travel); `CUSTOMER`/`PROVIDER`/`ADMIN` (cancel) | Enables live location tracking stream for customer; emit `booking.status_changed` |
| `PROVIDER_EN_ROUTE` | `IN_PROGRESS`, `CANCELLED` | Assigned `PROVIDER` (start); `CUSTOMER`/`PROVIDER`/`ADMIN` (cancel) | Sets `started_at`; emit `booking.status_changed` |
| `IN_PROGRESS` | `COMPLETED` | Assigned `PROVIDER` | Sets `completed_at`; closes live tracking stream; emit `booking.status_changed` |

**Concurrency Guarantees:**
- Every mutation loads the `Booking` entity with JPA `@Version` optimistic locking (or executes an atomic `UPDATE bookings SET status = :next, version = version + 1 WHERE id = :id AND status = :expected AND version = :version`).
- Conflicting concurrent updates (e.g., customer cancelling at the exact moment provider accepts) result in one winning transaction and an HTTP `409 Conflict` (`BOOKING_STATE_CONFLICT`) for the loser.
- Every successful transition inserts an immutable row into `booking_status_history` and an event into `outbox_events` **within the same ACID PostgreSQL transaction**.

---

## 3. Booking Creation Flow (With Idempotency & Outbox)

```mermaid
sequenceDiagram
    autonumber
    actor Customer
    participant API as BookingController
    participant Idem as IdempotencyService
    participant Svc as BookingService
    participant PG as PostgreSQL
    participant Relay as OutboxRelayWorker
    participant Kafka as Apache Kafka

    Customer->>API: POST /api/v1/bookings (Idempotency-Key: uuid)
    API->>Svc: createBooking(customerId, request, idempotencyKey)
    Svc->>Idem: Check idempotency_keys for (userId, path, key)

    alt Existing Key Found
        Idem->>PG: SELECT from idempotency_keys
        alt Request hash matches
            Idem-->>API: Return stored response_status + response_body
            API-->>Customer: 201/200 Replay (No duplicate booking)
        else Request hash differs
            Idem-->>API: 422 / 409 Idempotency Key Reuse Mismatch
        end
    else New Key
        Svc->>PG: BEGIN TRANSACTION
        Svc->>PG: Verify category active & provider ONLINE + verified + offers category
        Svc->>PG: INSERT INTO bookings (status=REQUESTED)
        Svc->>PG: INSERT INTO booking_status_history (NULL -> REQUESTED)
        Svc->>PG: INSERT INTO outbox_events (booking.created, status=PENDING)
        Svc->>PG: INSERT INTO idempotency_keys (key, request_hash, response_snapshot)
        Svc->>PG: COMMIT TRANSACTION
        Svc-->>API: BookingResponse
        API-->>Customer: 201 Created
    end

    Note over Relay,Kafka: Asynchronous Outbox Relay (decoupled from HTTP request)
    Relay->>PG: Poll PENDING/RETRY outbox_events (SKIP LOCKED)
    Relay->>Kafka: Produce to geopulse.booking.events (key = bookingId)
    Kafka-->>Relay: Broker Ack
    Relay->>PG: UPDATE outbox_events SET status = PUBLISHED
```

---

## 4. Real-Time Location Ingestion & WebSocket Message Flow

### 4.1 High-Level Real-Time Tracking Architecture

Providers send GPS coordinates periodically while `ONLINE` or during active bookings (`ACCEPTED`, `PROVIDER_EN_ROUTE`, `IN_PROGRESS`). Writing every raw GPS ping directly to PostgreSQL creates unnecessary write amplification; instead:

1. **Hot Path (Redis):** Every validated coordinate update immediately updates the provider's Redis hot-location hash and Geohash bucket index (for discovery), and checks whether the provider has active bookings.
2. **Real-Time Fan-Out (WebSocket + Redis Pub/Sub):** If the provider has an active booking in `ACCEPTED`, `PROVIDER_EN_ROUTE`, or `IN_PROGRESS`, the backend publishes a `LocationUpdateEvent` to Redis Pub/Sub (or STOMP broker relay), which pushes the coordinate frame **only** to the WebSocket topic authorized for that specific booking (`/topic/bookings.{bookingId}.tracking`).
3. **Cold/Audit Path (PostgreSQL + Kafka):**
   - `provider_profiles.active_latitude`, `active_longitude`, `active_geohash`, and `location_updated_at` are updated in PostgreSQL on a throttled cadence (e.g., when displacement exceeds a minimum threshold or elapsed interval exceeds a configurable threshold) so PostgreSQL remains a reliable fallback.
   - Sampled tracking points for active bookings are persisted to `provider_location_history` (either throttled synchronously or via Kafka `geopulse.location.events` consumer) for post-trip audit and dispute investigation.

### 4.2 Location Update & Tracking Sequence

```mermaid
sequenceDiagram
    autonumber
    actor Provider
    actor Customer
    participant WS as Spring WebSocket / STOMP
    participant LocSvc as LocationService
    participant Redis as Redis (Hot Geo + PubSub)
    participant PG as PostgreSQL
    participant Kafka as Apache Kafka

    Customer->>WS: SUBSCRIBE /topic/bookings.{bookingId}.tracking (JWT Authenticated)
    WS->>PG: Verify customer owns bookingId & status is trackable
    WS-->>Customer: Subscription Authorized

    Provider->>WS: SEND /app/provider.location {lat, lng, heading, speed, timestamp}
    WS->>LocSvc: handleLocationUpdate(providerUserId, payload)
    LocSvc->>LocSvc: Validate coordinates & rate limit (Redis)
    LocSvc->>LocSvc: Compute Precision-7 Geohash
    LocSvc->>Redis: Update hot location hash + Geohash bucket set (TTL)

    opt Throttled DB Checkpoint Exceeded
        LocSvc->>PG: UPDATE provider_profiles active_lat/lng/geohash
    end

    LocSvc->>PG: Lookup active trackable booking IDs for provider (cached in Redis)
    loop For each active trackable booking
        LocSvc->>Redis: Publish to tracking channel (bookingId, lat, lng, heading, ts)
        Redis-->>WS: Fan-out across API instances
        WS-->>Customer: MESSAGE /topic/bookings.{bookingId}.tracking
    end

    opt Active Booking Sampled Audit
        LocSvc->>Kafka: Async produce to geopulse.location.events (best-effort/sampled)
    end
```

> **Note on Kafka Dependency for Location:** Location streaming to the customer goes directly through backend + Redis Pub/Sub -> WebSocket for minimal latency and zero Kafka coupling on the live map path. Kafka receives sampled location events purely for asynchronous analytics and `provider_location_history` persistence.

---

## 5. Redis Caching & Ephemeral Data Strategy

PostgreSQL is always authoritative. Redis stores **only** cacheable or transient operational state:

| Use Case | Redis Key Pattern | Data Structure | Eviction / Invalidation | Purpose |
| :--- | :--- | :--- | :--- | :--- |
| **Service Categories** | `cache:categories:active` | String (JSON) | Short-to-medium TTL + explicit eviction on Admin category update | Avoids repeated DB reads on landing/search pages |
| **Provider Profile Summary** | `cache:provider:summary:{providerId}` | Hash / String (JSON) | TTL + explicit eviction on profile/verification update | Fast hydration during nearby search |
| **Provider Hot Location** | `geo:provider:loc:{providerId}` | Hash (`lat`, `lng`, `geohash`, `categoryIds`, `status`, `updatedAt`) | TTL (stale heartbeat expiry) + updated on ping/status change | Sub-second fresh coordinate lookup |
| **Geohash Category Buckets** | `geo:bucket:{categoryId}:{geohash6}` (and precision 4/5) | Set (`providerId`) | Members cleaned on `OFFLINE` status or stale-check during read | 9-cell candidate lookup without scanning all providers |
| **Provider Active Bookings** | `cache:provider:active-bookings:{providerId}` | Set (`bookingId`) | Updated/invalidated on booking state change + safety TTL | Fast lookup during GPS ping fan-out |
| **Rate Limiting** | `rl:{scope}:{identifier}:{window}` | String (Counter) | Window TTL (`EXPIRE`) | Protects auth, nearby search, and location endpoints |
| **WS Multi-Instance Fan-out** | `ws:tracking:booking:{bookingId}` | Redis Pub/Sub Channel | Ephemeral (no storage) | Ensures location/notification frames reach clients connected to any API replica |

**Cache Stampede & Invalidation Rules:**
- **Write-Invalidate:** Whenever `provider_profiles` or `service_categories` mutates in PostgreSQL, the service deletes/refreshes the corresponding Redis keys *after* transaction commit (using Spring `TransactionSynchronization.afterCommit()`).
- **No Unbounded Keys:** Every Redis key except bounded static structures either has an explicit TTL or is cleaned on status transition (`OFFLINE`).

---

## 6. Kafka Topics, Event Schemas & Reliability

### 6.1 Topic Catalog

| Topic Name | Partition Key | Producer | Consumer Group(s) | Purpose |
| :--- | :--- | :--- | :--- | :--- |
| `geopulse.booking.events` | `bookingId` | Outbox Relay | `notification-service-cg`, `analytics-audit-cg` | `booking.created`, `booking.status_changed` |
| `geopulse.provider.events` | `providerId` | Outbox Relay | `search-cache-sync-cg`, `analytics-audit-cg` | `provider.availability_changed`, `provider.verification_changed` |
| `geopulse.location.events` | `providerId` | Location Service | `location-history-cg`, `analytics-audit-cg` | Sampled `provider.location_updated` for audit/analytics |
| `geopulse.admin.events` | `targetId` | Outbox Relay | `analytics-audit-cg` | `admin.action_recorded` |
| `*.dlq` (Dead Letter Topics) | Original Key | Spring Kafka Error Handler | Ops / Admin Inspection | Poison messages after max retries |

> **Partitioning Rationale:** Partitioning `geopulse.booking.events` by `bookingId` guarantees strict ordering of all lifecycle transitions (`CREATED` -> `ACCEPTED` -> `IN_PROGRESS` -> `COMPLETED`) for a given booking.

### 6.2 Standard Event Envelope Schema (JSON)

All Kafka messages conform to a versioned event envelope:

```json
{
  "eventId": "0193a8b2-4f10-7c21-9b3a-8e4f5a6b7c8d",
  "eventType": "booking.status_changed",
  "schemaVersion": "1.0",
  "occurredAt": "2026-12-07T05:30:00Z",
  "producer": "geopulse-api",
  "correlationId": "req-9f8e7d6c-5b4a-3210",
  "traceParent": "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
  "aggregateType": "BOOKING",
  "aggregateId": "b8c1d2e3-f4a5-6789-0123-456789abcdef",
  "payload": {
    "bookingId": "b8c1d2e3-f4a5-6789-0123-456789abcdef",
    "customerId": "c1111111-2222-3333-4444-555555555555",
    "providerId": "p9999999-8888-7777-6666-555555555555",
    "categoryId": "cat-plumbing-01",
    "previousStatus": "REQUESTED",
    "newStatus": "ACCEPTED",
    "changedByUserId": "p9999999-8888-7777-6666-555555555555",
    "reason": null
  }
}
```

### 6.3 Additional Event Payload Definitions

- **`booking.created`** (`geopulse.booking.events`):
  ```json
  {
    "bookingId": "UUID",
    "customerId": "UUID",
    "providerId": "UUID",
    "categoryId": "UUID",
    "status": "REQUESTED",
    "serviceLatitude": 12.9716,
    "serviceLongitude": 77.5946,
    "serviceGeohash": "tdr1y",
    "quotedAmount": 450.00,
    "currency": "INR"
  }
  ```
- **`provider.availability_changed`** (`geopulse.provider.events`):
  ```json
  {
    "providerId": "UUID",
    "previousStatus": "OFFLINE",
    "newStatus": "ONLINE",
    "activeGeohash": "tdr1y9k"
  }
  ```
- **`provider.location_updated`** (`geopulse.location.events`):
  ```json
  {
    "providerId": "UUID",
    "activeBookingId": "UUID | null",
    "latitude": 12.9721,
    "longitude": 77.5951,
    "geohash": "tdr1y9m",
    "heading": 145.0,
    "speedKmh": 24.5,
    "recordedAt": "2026-12-07T05:31:12Z"
  }
  ```

### 6.4 Delivery Semantics, Retries & Idempotent Consumers

1. **Producer Guarantees:** Outbox Relay enables Kafka idempotent producer (`enable.idempotence=true`, `acks=all`). If publishing fails, `outbox_events` increments `retry_count` and sets `next_retry_at` with exponential backoff + jitter. After `max_retries`, status becomes `FAILED` and surfaces in Admin error inspection & Sentry.
2. **Consumer Idempotency:** Because Kafka provides **at-least-once** delivery, every consumer wraps business processing in a PostgreSQL transaction that first inserts `(event_id, consumer_group)` into `processed_events` (with a unique constraint). Duplicate deliveries hit the unique constraint and are acknowledged cleanly without repeating notifications or side effects.
3. **Consumer Retries & DLQ:** Transient consumer errors use Spring Kafka non-blocking retries (or exponential backoff) before routing unrecoverable payloads to `<topic>.dlq` with original headers and exception metadata.

---

## 7. Transaction Management & Error Handling

### 7.1 Transaction Boundaries

- **Keep Transactions Short & Local:** `@Transactional` wraps only PostgreSQL reads/writes (`Booking`, `BookingStatusHistory`, `OutboxEvent`, `IdempotencyKey`). Never perform HTTP calls, Redis blocking operations, or synchronous Kafka `get()` waits inside an open DB transaction.
- **Read-Only Optimization:** Query services use `@Transactional(readOnly = true)` to skip Hibernate dirty checking and enable read optimization.
- **Post-Commit Cache Sync:** Redis invalidations and immediate WebSocket notifications triggered from REST mutations run inside `TransactionSynchronizationManager` `afterCommit` hooks (or via the Kafka consumer) so clients never observe uncommitted state.

### 7.2 Uniform Error Handling

- Global `@RestControllerAdvice` maps domain exceptions, validation errors (`MethodArgumentNotValidException`), optimistic locking failures (`ObjectOptimisticLockingFailureException` -> `409 Conflict`), and authorization errors to **RFC 7807 `ProblemDetail`** JSON responses containing `type`, `title`, `status`, `detail`, `instance`, `errorCode`, and `traceId`.
- Unhandled `5xx` exceptions are logged in structured JSON, tagged with `traceId`/`userId` (no secrets/passwords), and reported to **Sentry**.

---

## 8. Observability & Error Investigation Design

- **Distributed Tracing (OpenTelemetry):** W3C `traceparent` headers propagate from React SPA -> Spring Boot HTTP -> `outbox_events.headers` -> Kafka message headers -> Kafka consumers.
- **Metrics (Micrometer -> OTel -> Grafana):**
  - HTTP request rate, error rate, and duration histograms by endpoint/status.
  - JVM memory, GC, HikariCP pool saturation, Redis command latency/errors.
  - Business metrics: bookings created/accepted/completed/cancelled, outbox pending depth & lag, Kafka consumer lag, active WebSocket connections.
- **Error Investigation (Admin + Sentry + Grafana):**
  - End-users see clean error messages with a support `traceId`.
  - Developers/Admins correlate `traceId` across Sentry stack traces, Grafana logs/traces, `admin_audit_logs`, and `outbox_events` (`status = 'FAILED'`).
