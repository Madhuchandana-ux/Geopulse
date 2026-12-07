# GeoPulse — System Architecture

> **Document Status:** Architecture Baseline (Pre-Implementation)  
> **Scope:** Modular Monolith Backend, React/TypeScript Frontend, Data & Messaging Infrastructure, Deployment & Decision Records

---

## 1. Executive Summary

GeoPulse is a real-time, location-based service dispatch platform connecting **Customers**, **Service Providers**, and **Administrators**. Customers discover nearby providers by service category and location, create bookings, and track assigned providers in real time. Providers manage availability, stream live location updates, and accept or progress bookings. Administrators oversee users, providers, bookings, operational analytics, and system errors.

GeoPulse is architected as a **Modular Monolith** backed by **PostgreSQL** (single source of truth), **Redis** (ephemeral cache, geo/hot location state, rate limiting, and optional WebSocket fan-out), and **Apache Kafka** (asynchronous domain events for decoupled side effects).

---

## 2. Core Architectural Principles

1. **Modular Monolith First:** All business domains live in a single deployable Java 21 / Spring Boot application (`services/api`) with strict package boundaries, explicit module APIs, and zero circular dependencies. This avoids distributed systems overhead (network hops, distributed transactions, multi-service CI/CD) while preserving clean seams for future extraction if scale warrants it.
2. **Clean Layered Architecture & SOLID:** Every domain module separates transport (`web`/`ws` controllers), application/domain services, and persistence (`repository`). Controllers contain zero business logic; domain rules reside in services and domain entities.
3. **PostgreSQL as Single Source of Truth:** All durable state—users, provider profiles, service categories, bookings, booking history, notifications, audit logs, and transactional outbox records—is persisted in PostgreSQL with Flyway-managed schema migrations.
4. **Redis for Ephemeral & Hot Data Only:** Redis caches read-heavy reference data, holds transient provider hot locations and geohash bucket indexes, enforces rate limits, and supports multi-instance WebSocket pub/sub. If Redis is flushed or restarted, the system recovers from PostgreSQL and fresh provider heartbeats without data loss.
5. **Kafka for Asynchronous Side Effects, Not Core Coupling:** Synchronous user workflows (authentication, nearby search, booking creation, state transitions) never depend on Kafka broker availability to succeed. Domain events are written to a PostgreSQL **Transactional Outbox** within the business transaction and published asynchronously to Kafka.
6. **Security & Privacy by Default:** Passwords are never stored in plaintext, credentials are injected via environment/secret management, WebSocket connections and subscriptions are authenticated and authorized, and precise provider coordinates are exposed only according to active discovery or booking permissions.

---

## 3. Repository Structure

The repository is organized as a unified monorepo separating frontend, backend, infrastructure, and documentation:

```text
GeoPulse/
├── .github/workflows/       # CI/CD pipelines (build, test, lint, deploy)
├── apps/
│   └── web/                 # React + TypeScript + Vite + Tailwind CSS SPA
├── services/
│   └── api/                 # Java 21 + Spring Boot modular monolith
├── infra/
│   ├── docker/              # Dockerfiles & local Docker Compose stack
│   ├── kafka/               # Topic definitions & local Kafka configuration
│   └── monitoring/          # OpenTelemetry, Grafana, Prometheus/alert configs
├── docs/                    # Architecture, database, API, security & planning docs
└── scripts/                 # Developer utility & verification scripts
```

---

## 4. High-Level System Architecture

```mermaid
flowchart TB
    subgraph Clients["Client Applications (Vercel / Browser)"]
        WebApp["React + TypeScript + Vite SPA<br/>(Customer / Provider / Admin Portals)"]
    end

    subgraph Edge["Edge & Transport"]
        HTTPS["HTTPS REST API (/api/v1)"]
        WSS["WSS STOMP over WebSocket (/ws)"]
    end

    subgraph Backend["services/api — Spring Boot Modular Monolith (Railway)"]
        Security["Security & Auth Filter / WS Interceptor"]
        subgraph Modules["Domain Modules"]
            Identity["Identity & Auth"]
            Provider["Provider & Discovery"]
            Booking["Booking & Dispatch"]
            Location["Location Tracking"]
            Notification["Notifications"]
            Admin["Admin & Analytics"]
        end
        OutboxRelay["Outbox Relay Worker"]
        KafkaConsumers["Kafka Event Consumers"]
    end

    subgraph Data["Data & Messaging Infrastructure"]
        PG[("PostgreSQL + Flyway<br/>(Source of Truth)")]
        Redis[("Redis<br/>(Cache, Hot Geo, Rate Limit, Pub/Sub)")]
        Kafka[["Apache Kafka<br/>(Async Event Bus)"]]
    end

    subgraph Observability["Monitoring & Telemetry"]
        OTel["OpenTelemetry Collector"]
        Grafana["Grafana Dashboards"]
        Sentry["Sentry Error Tracking"]
    end

    WebApp -->|REST JSON| HTTPS
    WebApp <-->|Real-Time Frames| WSS
    HTTPS --> Security
    WSS --> Security
    Security --> Modules

    Modules -->|ACID Transactions| PG
    Modules -->|Cache / Hot State / PubSub| Redis
    OutboxRelay -->|Poll Pending Events| PG
    OutboxRelay -->|Publish| Kafka
    Kafka -->|Consume| KafkaConsumers
    KafkaConsumers --> Notification
    KafkaConsumers --> Admin
    KafkaConsumers -->|Idempotency & Read Models| PG

    Backend -->|Errors & Exceptions| Sentry
    Backend -->|Traces & Metrics| OTel
    OTel --> Grafana
    WebApp -->|Frontend Errors| Sentry
```

---

## 5. Modular Monolith Structure & Component Responsibilities

### 5.1 Backend Module Boundaries (`services/api`)

Inside `services/api`, packages are organized by business capability rather than solely by global technical layer. Each module owns its controllers, services, repositories, and entities, communicating across modules through explicit public service interfaces or Spring application events / Kafka outbox events.

| Module | Package (`com.geopulse.<module>`) | Primary Responsibilities | Owned Tables |
| :--- | :--- | :--- | :--- |
| **identity** | `identity` | Registration, login, password hashing, JWT issuance, refresh token rotation, user account status | `users`, `refresh_tokens` |
| **provider** | `provider` | Provider onboarding, profile management, service category catalog, availability status, Geohash + Haversine nearby discovery | `service_categories`, `provider_profiles`, `provider_services` |
| **location** | `location` | Live coordinate ingestion, coordinate validation, Geohash computation, Redis hot-location updates, sampled location audit persistence, WebSocket fan-out authorization | `provider_location_history` |
| **booking** | `booking` | Booking creation, idempotency enforcement, booking state machine, optimistic concurrency, status transition history, outbox emission | `bookings`, `booking_status_history`, `idempotency_keys` |
| **notification** | `notification` | Consumes booking events from Kafka, persists in-app notifications, pushes real-time alerts over WebSocket | `notifications`, `processed_events` |
| **admin** | `admin` | User/provider moderation, booking monitoring, operational KPIs/analytics queries, outbox failure inspection, admin audit trail | `admin_audit_logs` |
| **common / platform** | `common` | Security config, JWT/WS auth, RFC 7807 exception handler, outbox relay (`outbox_events`), Redis utilities, OpenTelemetry/Sentry correlation | `outbox_events` |

**Dependency Rules:**
- Controllers depend only on their own module's application service(s) and DTOs.
- Cross-module reads (e.g., `booking` verifying a `provider` exists and is eligible) go through a narrow, documented module interface (e.g., `ProviderReadPort`) rather than injecting another module's JPA repository directly.
- Cross-module side effects (e.g., `booking` notifying `notification`) happen asynchronously via `outbox_events` -> Kafka.

### 5.2 Frontend Responsibilities (`apps/web`)

- **Role-Aware Routing & Portals:** Dedicated views for Customer (search, map/list discovery, booking checkout, live tracking, history), Provider (onboarding, availability toggle, incoming booking queue, live GPS broadcaster, job status controls), and Admin (user/provider management, live booking table, operational metrics, failed outbox/error view).
- **State & Networking Layer:** Typed REST API client with automatic access-token refresh coordination and `Idempotency-Key` generation on booking creation; STOMP WebSocket client with exponential backoff reconnect and REST state resynchronization upon reconnection.
- **Map & Location Integration:** Browser Geolocation API abstraction for provider broadcasting and customer location selection, paired with map visualization for nearby providers and active booking tracking.
- **Frontend Telemetry:** Sentry browser SDK for unhandled exceptions and API error boundaries (stripping PII and tokens).

### 5.3 Infrastructure Responsibilities

- **PostgreSQL:** Authoritative relational store with ACID transactions, foreign-key integrity, optimistic locking (`version`), and Flyway migrations.
- **Redis:**
  - Read-through / cache-aside for `service_categories` and public `provider_profiles`.
  - Ephemeral hot location index (`geohash` bucket sets + provider location hashes with TTL) for fast nearby candidate lookup.
  - Rate limiting counters (auth, search, location pings).
  - WebSocket STOMP pub/sub relay or Redis Pub/Sub broadcast channel when running multiple backend instances.
- **Apache Kafka:** Durable event streaming backbone for asynchronous workflows (booking notifications, audit/analytics projection, location history archival).
- **Monitoring Stack:** OpenTelemetry SDK + Collector for distributed traces (HTTP -> Outbox -> Kafka -> Consumer) and JVM/business metrics, Grafana for dashboards/alerts, and Sentry for stack-trace aggregation and release tracking.

---

## 6. Deployment Architecture

```mermaid
flowchart LR
    User["Users (Customer / Provider / Admin)"]
    Vercel["Vercel Edge Network<br/>(apps/web Static SPA)"]
    GH["GitHub Actions CI/CD"]

    subgraph Railway["Railway Cloud Environment"]
        API["services/api Container<br/>(Java 21 / Spring Boot)"]
        PG[("Managed PostgreSQL")]
        Redis[("Managed Redis")]
        Kafka[("Managed Kafka / Redpanda-compatible Broker")]
    end

    subgraph Telemetry["External / Managed Observability"]
        Sentry["Sentry SaaS"]
        Grafana["Grafana Cloud / OTel Collector"]
    end

    User -->|HTTPS| Vercel
    User -->|HTTPS REST & WSS| API
    GH -->|Build, Test, Deploy| Vercel
    GH -->|Build, Test, Deploy| API
    API --> PG
    API --> Redis
    API --> Kafka
    API --> Sentry
    API --> Grafana
```

- **Local Development:** `infra/docker/docker-compose.yml` provisions PostgreSQL, Redis, Kafka (KRaft mode—no ZooKeeper), and optional local Grafana/OTel/Prometheus containers so developers and Testcontainers mirror production topology.
- **Frontend Hosting (Vercel):** Serves the built Vite React SPA with environment-configured `VITE_API_BASE_URL` and `VITE_WS_URL`. Preview deployments are generated per pull request.
- **Backend Hosting (Railway):** Runs containerized `services/api` (multi-stage Maven/Gradle + Eclipse Temurin JRE 21 image). Flyway runs schema migrations automatically on startup (with migration locking in PostgreSQL).
- **CI/CD (GitHub Actions):** Validates backend unit + Testcontainers integration tests, frontend lint/typecheck/build, and triggers deployments on protected branches.

---

## 7. Resolved Architectural Decisions

The following decisions have been confirmed for MVP implementation:

### Decision 1: Modular Monolith vs. Microservices
- **Resolved:** **Modular Monolith** in `services/api`. Allows atomic PostgreSQL transactions across booking, history, idempotency, and outbox records while keeping Railway deployment simple and preserving clean package boundaries (`identity`, `provider`, `location`, `booking`, `notification`, `admin`, `common`).

### Decision 2: Geospatial Indexing Strategy
- **Resolved:** Application-level **Geohash (Base32) + 9-cell neighbor expansion + Haversine filtering** backed by Redis hot location buckets and PostgreSQL indexed `active_geohash` as the permanent source of truth and fallback.

### Decision 3: Booking Dispatch Model & Map Provider
- **Resolved:** **Direct Customer Selection** for MVP (Customer discovers nearby verified online providers on a **Leaflet + OpenStreetMap** map and selects a provider). Automated broadcast dispatch remains a clean future extension on the same booking/outbox engine.

### Decision 4: Transactional Outbox & Kafka Topology
- **Resolved:** **Transactional Outbox (`outbox_events`)** in PostgreSQL with an asynchronous relay worker. Local development runs **Apache Kafka in KRaft mode** via Docker Compose; production uses a managed Kafka-compatible provider selected after verifying availability and pricing.

### Decision 5: WebSocket Protocol & Scaling Strategy
- **Resolved:** **STOMP over WebSocket** (`/ws`) with JWT authentication on `CONNECT`, booking-participation authorization on `SUBSCRIBE`, and Redis Pub/Sub distribution for horizontal scaling.

### Decision 6: Authentication Token Transport
- **Resolved:** Short-lived JWT Access Token in memory (`Authorization: Bearer` header) + Refresh Token in `HttpOnly` cookie with rotation, reuse detection, and CSRF/Origin protection on cookie-backed refresh/logout flows. See [SECURITY.md](./SECURITY.md) for details.

---

## 8. Cross-Cutting Reliability & Scalability Considerations

- **No Kafka Hard Dependency on Core Paths:** Booking creation, acceptance, status updates, and location updates succeed against PostgreSQL/Redis even if Kafka is temporarily unavailable; `outbox_events` buffers events until Kafka recovers.
- **Graceful Redis Degradation:** If Redis is unavailable or cold, nearby search falls back to PostgreSQL (`provider_profiles` indexed on `availability_status` + `active_geohash`), and category/profile reads fall back to PostgreSQL with circuit-breaker/timeout protection so Redis outages do not crash requests.
- **Concurrency & Double-Booking Prevention:** `bookings` and `provider_profiles` use `@Version` optimistic locking; booking state transitions enforce valid state machine edges in a single database transaction.
- **Load & Performance Verification:** Exact throughput, latency percentiles, and connection limits are **not assumed** in advance; they will be baselined using **k6** and **Apache JMeter** test suites (see [IMPLEMENTATION_PLAN.md](./IMPLEMENTATION_PLAN.md)).

---

## 9. Related Documentation

- [System Design Deep Dive](./architecture/system-design.md) — Sequence diagrams, Geohash algorithm, Kafka schemas, Redis strategy, WebSocket flows.
- [Database Architecture](./DATABASE.md) — PostgreSQL schema, indexing, Flyway plan, concurrency & lifecycle.
- [Entity-Relationship Diagram](./database/ER-DIAGRAM.md) — Visual schema relationships and cardinalities.
- [API Specification](./API_SPEC.md) — REST endpoints, DTOs, error model, WebSocket/STOMP contracts.
- [Security Architecture](./SECURITY.md) — Auth, RBAC, WebSocket authorization, rate limiting, threat model.
- [Implementation Plan](./IMPLEMENTATION_PLAN.md) — Phased delivery roadmap, testing strategy, CI/CD & verification.
