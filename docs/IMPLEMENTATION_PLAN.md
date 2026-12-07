# GeoPulse — Phased Implementation, Testing & Deployment Plan

> **Status:** Planning Baseline (Awaiting Architecture Approval)  
> **Scope:** Incremental Vertical Delivery Roadmap, Multi-Layer Testing Strategy, CI/CD & Production Readiness

---

## 1. Implementation Approach

GeoPulse will be built in **7 incremental vertical phases**, starting from reproducible local infrastructure and progressing through identity, geospatial discovery, booking dispatch, real-time tracking, admin/observability, and load-tested deployment. Each phase produces verifiable, tested increments without speculative abstractions.

---

## 2. Phased Delivery Roadmap

### Phase 1: Infrastructure, Scaffolding & Baseline Observability
- **Scope:**
  - `infra/docker/docker-compose.yml`: PostgreSQL 16, Redis 7, Apache Kafka (KRaft mode), OpenTelemetry Collector, and Grafana/Prometheus local profiles.
  - `services/api`: Java 21 + Spring Boot project skeleton (Spring Web, Security, Data JPA, Validation, WebSocket, Actuator, Flyway, Kafka, Redis, OpenTelemetry, Sentry).
  - `apps/web`: React + TypeScript + Vite + Tailwind CSS application shell with routing, API client wrapper, and error boundary.
  - `V1__...` baseline health check & common RFC 7807 `ProblemDetail` exception handler.
- **Exit Criteria:** Local stack boots via Docker Compose; `/actuator/health` reports UP; React SPA connects to backend `/api/v1` with CORS configured; OpenTelemetry traces and test Sentry errors verified locally.

### Phase 2: Identity, Authentication & Security Foundation
- **Scope:**
  - Flyway `V1` (`users`, `refresh_tokens`).
  - `identity` module: registration (`CUSTOMER`/`PROVIDER`), login, Argon2id/BCrypt password hashing, JWT access token generation/validation, opaque refresh token rotation with reuse detection, logout, `/auth/me`.
  - Spring Security filter chain + `@PreAuthorize` method security + Redis rate limiting for auth endpoints.
  - Frontend login/register pages, in-memory token store, automatic refresh interceptor.
- **Exit Criteria:** Full unit + Testcontainers integration coverage for registration, login, token rotation, reuse revocation, and role guards.

### Phase 3: Service Categories, Provider Profiles & Geohash Discovery
- **Scope:**
  - Flyway `V2` & `V7` (`service_categories`, `provider_profiles`, `provider_services`, default category seed).
  - `provider` module: provider onboarding, profile/service CRUD, availability toggle (requires `VERIFIED`), Geohash Base32 encoder + 8-neighbor generator + Haversine calculator.
  - Redis hot geo index (`geo:bucket:*`, `geo:provider:loc:*`) + category/profile cache-aside + PostgreSQL fallback query.
  - Frontend Customer discovery UI (category filter, radius selector, map/list results) and Provider profile/availability console.
- **Exit Criteria:** Boundary-crossing Geohash tests pass (providers across cell borders discovered accurately); Redis outage fallback to PostgreSQL verified via Testcontainers.

### Phase 4: Booking Lifecycle, Idempotency & Transactional Outbox
- **Scope:**
  - Flyway `V3` & `V5` (`bookings`, `booking_status_history`, `idempotency_keys`, `outbox_events`, `processed_events`, `notifications`).
  - `booking` module: idempotent booking creation (`Idempotency-Key`), strict booking state machine, optimistic locking (`@Version`), atomic `booking_status_history` + `outbox_events` persistence.
  - `common` Outbox Relay worker polling `PENDING`/`RETRY` events (`FOR UPDATE SKIP LOCKED`) and publishing to Kafka with exponential backoff.
  - `notification` Kafka consumer with `processed_events` deduplication + REST notification inbox endpoints.
  - Frontend Customer booking flow & history; Provider incoming request queue & job status controls.
- **Exit Criteria:** Concurrent accept/cancel conflict returns `409`; duplicate `Idempotency-Key` replays stored response; Kafka consumer handles duplicate deliveries idempotently; booking succeeds even when Kafka container is stopped (outbox drains once Kafka restarts).

### Phase 5: Real-Time Location Tracking & Authenticated WebSockets
- **Scope:**
  - Flyway `V4` (`provider_location_history`).
  - Spring WebSocket + STOMP `/ws` configuration with `ChannelInterceptor` JWT auth (`CONNECT`) and resource-level subscription authorization (`SUBSCRIBE` on `/topic/bookings.{id}.tracking`).
  - `location` module: WS `/app/provider.location` + REST fallback, Redis hot-location updates, Redis Pub/Sub multi-instance fan-out, throttled DB checkpoints, and sampled Kafka `geopulse.location.events` archival.
  - Push real-time notifications & booking status events to `/user/queue/notifications` and `/user/queue/bookings`.
  - Frontend live tracking map view for Customers and GPS publisher hook for Providers with reconnect resync.
- **Exit Criteria:** Unauthorized customer subscription to another user's booking tracking topic is rejected; live location updates stream smoothly to authorized active booking subscriber; reconnect triggers REST resync.

### Phase 6: Admin Portal, Operational Analytics & Error Investigation
- **Scope:**
  - Flyway `V6` (`admin_audit_logs`).
  - `admin` module: user status moderation, provider verification workflow, category management, global booking monitor, operational analytics overview, failed outbox inspection & manual retry, immutable audit logging.
  - Grafana dashboards (HTTP, JVM, HikariCP, Redis, Outbox lag, Kafka consumer lag, WebSocket active sessions) + Sentry release/trace linking.
  - Frontend Admin dashboard & operational investigation views.
- **Exit Criteria:** Every privileged admin action writes an `admin_audit_logs` record with `traceId`; admin can verify a pending provider enabling discovery; failed outbox simulation visible and retryable from Admin API/UI.

### Phase 7: Hardening, Load Testing & Production Deployment
- **Scope:**
  - GitHub Actions CI/CD workflows (backend tests, frontend lint/typecheck/build, Docker image validation, Postman/Newman smoke run).
  - k6 and Apache JMeter test suites in `docs/testing/` and `scripts/` to establish empirical latency/throughput baselines.
  - Production deployment to Vercel (`apps/web`) and Railway (`services/api` + managed PostgreSQL, Redis, Kafka) with environment secrets, CORS allowlist, and monitoring alerts.
- **Exit Criteria:** All automated CI checks pass; baseline load reports recorded; end-to-end smoke verification passes in deployed staging/production environment.

---

## 3. Comprehensive Testing Strategy

### 3.1 Testing Pyramid & Tooling

| Test Layer | Tools | Scope & Responsibilities |
| :--- | :--- | :--- |
| **Backend Unit Tests** | **JUnit 5, Mockito** | Pure domain logic: Geohash encoding & 9-cell neighbor math, Haversine distance edge cases (antimeridian, poles, zero distance), booking state machine transition matrix, idempotency hash verification, JWT parsing, rate-limit calculations |
| **Backend Integration Tests** | **Spring Boot Test, Testcontainers** (PostgreSQL, Redis, Kafka) | Real Flyway migrations, JPA queries & partial Geohash indexes, `@Version` optimistic locking race conditions, Redis fallback behavior, Outbox Relay -> Kafka -> Consumer idempotency (`processed_events`), WebSocket STOMP `CONNECT`/`SUBSCRIBE` security |
| **Frontend Tests** | **Vitest, React Testing Library** (plus Playwright E2E optional) | Role-gated routing, booking state UI transitions, STOMP reconnect/resync hooks, form validation |
| **API Contract & Functional Suite** | **Postman + Newman** | End-to-end user journeys (Customer register -> search -> book -> track; Provider verify -> online -> accept -> complete; Admin audit/outbox) executed against local Docker or staging |
| **Load & Concurrency Testing** | **k6 & Apache JMeter** | Empirical performance baselining and bottleneck identification (see Section 3.2) |

### 3.2 Load & Performance Testing Plan (k6 & Apache JMeter)

> **Engineering Standard Note:** GeoPulse does **not** assume or fabricate latency/throughput numbers prior to empirical measurement. All Service Level Indicators (SLIs) will be baselined using **k6** and **Apache JMeter** against a production-like Docker/staging topology.

- **k6 Scenarios (Developer-Friendly Scripting & WebSocket Concurrency):**
  1. *Nearby Discovery Read Stress:* Simulate concurrent `GET /api/v1/providers/nearby` across randomized coordinates and categories to measure p50/p95/p99 latency with warm Redis vs. cold PostgreSQL fallback.
  2. *WebSocket Location Fan-Out:* Simulate $N$ providers publishing `/app/provider.location` frames at fixed intervals while $M$ customers subscribe to `/topic/bookings.{id}.tracking`, measuring delivery lag, memory usage, and dropped frames.
  3. *Spike / Rate-Limit Verification:* Burst login and search requests to verify Redis rate limiters return `429 Too Many Requests` cleanly without exhausting HikariCP connections.
- **Apache JMeter Scenarios (Sustained Enterprise Workflow Throughput):**
  1. *End-to-End Dispatch Mix:* Thread groups mixing registration/login, nearby search, idempotent `POST /api/v1/bookings`, provider accept/status transitions, and booking history reads under sustained load.
  2. *Outbox & Kafka Backlog Drain:* Measure `outbox_events` queue depth and consumer processing lag under sustained booking creation bursts.

---

## 4. CI/CD Pipeline Architecture

```mermaid
flowchart LR
    PR["Pull Request / Push"] --> CI["GitHub Actions CI"]
    subgraph CI_Jobs["Parallel Validation Jobs"]
        BE["Backend Job:<br/>Build + JUnit + Mockito + Testcontainers"]
        FE["Frontend Job:<br/>Typecheck + Lint + Build + Unit Tests"]
        SEC["Static Checks:<br/>Secret Scan + Dependency Audit"]
    end
    CI --> CI_Jobs
    CI_Jobs -->|Merge to main| CD["Deployment Stage"]
    CD -->|Deploy SPA| Vercel["Vercel (apps/web)"]
    CD -->|Build & Deploy Container| Railway["Railway (services/api)"]
    Railway -->|Startup| Flyway["Flyway Auto-Migration"]
    CD -->|Post-Deploy| Smoke["Newman / Health Smoke Check"]
```

- **Secret Hygiene in CI:** GitHub Actions uses encrypted repository/environment secrets (`RAILWAY_TOKEN`, `VERCEL_TOKEN`, `SENTRY_AUTH_TOKEN`); `.env` files are never committed.
- **Database Migration Safety:** Flyway runs before application traffic switches on Railway; backward-compatible migrations ensure rolling deploys do not break older instances mid-rollout.

---

## 5. Risks & Mitigations

| Risk | Impact | Mitigation |
| :--- | :--- | :--- |
| **Cross-Origin Cookie Blocking (`vercel.app` vs `railway.app`)** | Refresh token cookie dropped by browsers (Safari ITP / Chrome third-party cookie rules) | Use custom subdomains (`app.<domain>` & `api.<domain>`) sharing the same root domain so `SameSite=Lax` works reliably; document fallback for staging |
| **Redis Outage or Eviction Causes Empty Search Results** | Customers see zero nearby providers despite active providers existing | Automatic fallback to PostgreSQL partial index on `provider_profiles`; providers refresh Redis via periodic heartbeats |
| **High-Frequency GPS Pings Saturate PostgreSQL** | Connection pool exhaustion & table bloat | Route live pings to Redis + Pub/Sub; throttle PostgreSQL checkpoints by distance/time; sample `provider_location_history` |
| **Outbox Polling Contention Across Multiple Replicas** | Duplicate Kafka event emission by competing API instances | Use PostgreSQL `SELECT ... FOR UPDATE SKIP LOCKED` in Outbox Relay + Kafka idempotent producer + consumer `processed_events` deduplication |
| **Stale Provider Locations Shown in Discovery** | Customers book providers who lost connectivity without toggling `OFFLINE` | Enforce heartbeat freshness filter (`location_updated_at`) during discovery and Redis TTL expiration on hot locations |

---

## 6. Resolved Architectural & Product Decisions

1. **Booking Dispatch Model:** **Direct Customer Selection** for MVP (Customer selects a nearby provider from search results); designed cleanly to support automated dispatch later.
2. **Authentication & Cookie Strategy:** Short-lived JWT access token in memory + `HttpOnly` refresh token cookie with rotation, reuse detection, and CSRF Origin/Referer checks.
3. **Kafka Topology:** Local **Apache Kafka in KRaft mode** via Docker Compose; managed Kafka-compatible provider for production after verifying availability and pricing.
4. **Frontend Map Provider:** **Leaflet + OpenStreetMap** for the initial implementation.
