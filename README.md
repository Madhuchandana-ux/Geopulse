# GeoPulse

[![GeoPulse CI](https://github.com/Madhuchandana-ux/Geopulse/actions/workflows/ci.yml/badge.svg)](https://github.com/Madhuchandana-ux/Geopulse/actions/workflows/ci.yml)

**Real-Time Location Discovery & Intelligent Local Service Dispatch Platform**

- **Authoritative Interview Demo:** Runs **100% locally** via `.\scripts\start-local.ps1` (`http://localhost:5173` + Docker Compose PostgreSQL, Redis, and Kafka KRaft) with zero dependency on Railway or cloud services.
- **Temporary Trial Hosted Preview (Availability Not Guaranteed):**
  - Frontend (Vercel): https://geopulse-neon-ten.vercel.app
  - Backend (Railway Trial): https://charming-bravery-production-db122af6.up.railway.app *(free trial deployment only — omits Redis & Kafka and may expire or sleep; use the local stack for complete feature verification).*

GeoPulse is a full-stack service dispatch platform connecting customers with verified nearby service providers using Geohash spatial indexing, idempotent booking workflows, transactional outbox event streaming via Apache Kafka, and authenticated real-time STOMP WebSocket tracking.

---

## Problem Statement & Solution

Local on-demand service marketplaces require:
1. **Low-latency spatial discovery** without expensive full-table scans on every search.
2. **Strict booking consistency** so retries, double-clicks, or concurrent accept/cancel actions never create duplicate bookings or invalid state transitions.
3. **Reliable asynchronous notifications** even if the message broker experiences transient outages.
4. **Authorized real-time tracking** so only participants of an active job can view live provider coordinates.

GeoPulse solves this with a Java 21 / Spring Boot 3 modular monolith backed by PostgreSQL 16 (Flyway-migrated source of truth), Redis 7 (hot Geohash buckets, category cache, and fixed-window rate limiting), Apache Kafka 3.9 KRaft (transactional outbox + `processed_events` deduplication), STOMP over WebSocket (JWT `CONNECT` + booking-scoped `SUBSCRIBE` authorization), and a React + TypeScript + Leaflet SPA.

---

## Architecture

### Authoritative Local Architecture (Full Feature Stack)

```mermaid
flowchart LR
    subgraph Local["Complete Local Stack (Docker Compose + Localhost — No Cloud Needed)"]
        WebL["React + TypeScript + Leaflet SPA<br/>(http://localhost:5173 Vite Dev Proxy)"]
        WebL -->|"REST /api/v1 & WS /ws"| ApiL["Spring Boot 3.5 Modular Monolith<br/>(http://localhost:8080, profile: default,demo)"]
        ApiL -->|"JPA + Flyway V1-V7"| PgL[("PostgreSQL 16 (:5432)<br/>Users, Providers, Bookings,<br/>Outbox, Notifications, Audits")]
        ApiL -->|"Hot Geo Sets, Cache, Rate Limit"| RedisL[("Redis 7 (:6379)")]
        ApiL -->|"OutboxRelayScheduler<br/>ProducerRecord + Headers"| KafkaL[("Apache Kafka 3.9 KRaft (:9092)")]
        KafkaL -->|"NotificationEventConsumer<br/>processed_events Idempotency"| ApiL
    end
```

### Hosted Trial Topology (Vercel + Railway Free Tier)

```mermaid
flowchart LR
    subgraph Cloud["Temporary Hosted Trial (PostgreSQL Fallback Only)"]
        WebC["Vercel SPA"] -->|"HTTPS /api/v1 & WSS /ws"| ApiC["Railway API (prod profile,<br/>KAFKA_LISTENER_AUTO_STARTUP=false)"]
        ApiC -->|"JDBC + Flyway V1-V7<br/>(Geo & Readiness Fallback)"| PgC[("Railway Managed PostgreSQL")]
    end
```

> [!NOTE]
> Railway free-tier hosting provisions PostgreSQL only (no cloud Redis or managed Kafka). Full Redis hot-geo caching/rate-limiting and Kafka transactional outbox execution are demonstrated locally via Docker Compose.

Further architecture notes: [ARCHITECTURE.md](docs/ARCHITECTURE.md) and [system-design.md](docs/architecture/system-design.md).

---

## Technology Stack

- **Backend:** Java 21 (Temurin), Spring Boot 3.5.16, Spring Security (JWT + `HttpOnly` Refresh Cookies), Spring Data JPA, Hibernate 6, Flyway, Spring WebSocket (STOMP), Spring Kafka, OpenAPI/Springdoc, Micrometer/OpenTelemetry/Sentry
- **Frontend:** React 18, TypeScript, Vite, Tailwind CSS, TanStack Query, React Router, Leaflet, `@stomp/stompjs`, Lucide Icons, Vitest + React Testing Library
- **Data & Messaging:** PostgreSQL 16, Redis 7, Apache Kafka 3.9 (KRaft)
- **DevOps & Deployment:** Multi-stage Docker (`services/api/Dockerfile`), Docker Compose (`infra/docker/docker-compose.yml`), GitHub Actions (`.github/workflows/ci.yml`), Railway (`railway.toml`), Vercel (`apps/web/vercel.json`)

---

## Major Features

- **Authentication & Role-Based Access:** Registration (`CUSTOMER` / `PROVIDER`), login, BCrypt-12 password hashing, short-lived HMAC-SHA256 JWT access tokens, `HttpOnly` refresh token rotation with reuse family revocation, and CSRF `Origin`/`Referer` enforcement.
- **Geohash Provider Discovery:** Base32 Geohash encoding + 9-cell neighbor search + Haversine filtering (`GET /api/v1/providers/nearby`) using Redis hot-location buckets with automatic PostgreSQL fallback. Public provider endpoints redact live coordinates.
- **Idempotent Booking Lifecycle:** `POST /api/v1/bookings` protected by `Idempotency-Key` SHA-256 request hashing (replays identical payloads, rejects mismatches with `409 Conflict`), strict state machine (`REQUESTED` → `ACCEPTED` / `REJECTED` → `PROVIDER_EN_ROUTE` → `IN_PROGRESS` → `COMPLETED`, plus `CANCELLED` / `EXPIRED`), `@Version` optimistic locking, and immutable `booking_status_history`.
- **Authenticated Live Tracking:** Providers publish coordinates via STOMP `/app/provider.location` or `PUT /api/v1/providers/me/location`. `StompAuthChannelInterceptor` enforces JWT on `CONNECT`, `PROVIDER` role on `SEND`, and booking-participant authorization on `SUBSCRIBE /topic/bookings/{bookingId}/tracking` (only while trackable).
- **Transactional Outbox & Notifications:** Domain changes atomically write `outbox_events`. `OutboxRelayScheduler` publishes to Kafka with `X-Event-Id` and `X-Event-Type` headers and exponential backoff. `NotificationEventConsumer` deduplicates via `processed_events` (`ON CONFLICT DO NOTHING`) and stores in-app notifications (`/api/v1/notifications`).
- **Admin Operations Console (`/admin`):** Analytics KPIs, user status moderation, provider verification (`VERIFIED` / `REJECTED` / `SUSPENDED`), category CRUD with Redis cache eviction, global booking monitor, failed outbox inspection/manual retry, and immutable `admin_audit_logs`.

---

## Database Design

Schema is managed via Flyway migrations (`services/api/src/main/resources/db/migration/`):
- `V1__init_identity_tables.sql` — `users`, `refresh_tokens`
- `V2__init_provider_and_category_tables.sql` — `service_categories`, `provider_profiles`, `provider_services`
- `V3__init_booking_tables.sql` — `bookings`, `booking_status_history`, `idempotency_keys`
- `V4__init_location_history_table.sql` — `provider_location_history`
- `V5__init_notification_and_outbox_tables.sql` — `notifications`, `outbox_events`, `processed_events`
- `V6__init_admin_audit_logs.sql` — `admin_audit_logs`
- `V7__seed_default_service_categories.sql` — 6 default categories (`Plumbing`, `Electrical`, `HVAC & Cooling`, `Roadside Assistance`, `Appliance Repair`, `Locksmith`)

See [DATABASE.md](docs/DATABASE.md) and [ER-DIAGRAM.md](docs/database/ER-DIAGRAM.md).

---

## API Documentation

- **Specification:** [docs/API_SPEC.md](docs/API_SPEC.md)
- **Interactive Swagger UI (local dev):** `http://localhost:8080/swagger-ui.html` (disabled by default in `prod` unless `SWAGGER_ENABLED=true`)
- **OpenAPI JSON:** `http://localhost:8080/v3/api-docs`

---

## Running GeoPulse Without Railway

GeoPulse runs **completely independently on Windows (`D:\GeoPulse`)** with Docker Compose, Java 21, and Node.js — even if Railway trial credits expire or all cloud services are deleted.

### Fresh Windows Machine Prerequisites & Required Ports

- **Git** (`git --version`)
- **Docker Desktop** running with Linux containers (`docker info` & `docker compose version`)
- **Java 21 (Eclipse Adoptium Temurin)** (`java -version` >= 21; included `services/api/mvnw.cmd` downloads Maven dependencies cleanly on first build)
- **Node.js 20+ & npm** (`node -v`, `npm -v`)
- **Required local ports:** `5173` (Vite SPA + API/WS proxy), `8080` (Spring Boot API), `5432` (PostgreSQL 16), `6379` (Redis 7), `9092` (Kafka 3.9 KRaft)

> [!IMPORTANT]
> **First-Time vs Offline Readiness:** Initial `npm install`, Maven build, and `docker compose up` require internet once to download npm/Maven packages and Docker images. After dependencies and Docker images are cached locally, the entire GeoPulse demo runs without Railway or any cloud service. (Only external OpenStreetMap PNG basemap tiles require internet; GeoPulse API, DB, Redis, Kafka, STOMP WebSockets, and Leaflet map overlays/markers work offline.)

### One-Command Startup & Shutdown (`D:\GeoPulse`)

```powershell
# 1. Start PostgreSQL, Redis, Kafka (KRaft), Spring Boot (default,demo), and Vite Frontend
.\scripts\start-local.ps1

# 2. Stop backend and frontend processes safely (preserves persistent Docker volumes)
.\scripts\stop-local.ps1

# Optional: also pause Docker containers without deleting database volumes
.\scripts\stop-local.ps1 -StopContainers
```

What `.\scripts\start-local.ps1` does automatically:
1. Checks Docker Desktop, Docker Compose v2, Java 21+, Node.js, and npm upfront with actionable errors.
2. Creates `infra/docker/.env` and gitignored `.env.local` on first run (never overwriting existing credentials), and scrubs cloud/Railway/Vercel env vars so Vite routes `/api/v1` and `/ws` strictly through the local proxy (`http://localhost:8080`).
3. Starts `geopulse-postgres`, `geopulse-redis`, `geopulse-kafka`, and `geopulse-kafka-init`, waiting for every healthcheck (`healthy`).
4. Automatically builds/rebuilds `services/api/target/api-0.1.0-SNAPSHOT.jar` when missing or stale, starts Spring Boot (`SPRING_PROFILES_ACTIVE=default,demo`) on `http://localhost:8080`, seeds idempotent local demo data, and starts Vite on `http://localhost:5173`.
5. Verifies `/actuator/health` (`UP`) and `http://localhost:5173` (`200`) without printing secrets to terminal logs.

### Interview Demo Accounts & Safe Credential Retrieval

Demo seeding runs **only** when `SPRING_PROFILES_ACTIVE` includes `demo` (and is explicitly blocked if `prod` is active), reuses existing accounts cleanly, and reads `GEOPULSE_DEMO_PASSWORD` from gitignored `.env.local`:

```powershell
# Retrieve your generated local demo password privately before an interview:
Select-String -Path .env.local -Pattern "GEOPULSE_DEMO_PASSWORD|BOOTSTRAP_ADMIN"
```

| Role | Email | Initial Seeded State |
| :--- | :--- | :--- |
| **Admin** | `admin@geopulse.local` | Active administrator (`Admin Console`, audit logs, category & outbox ops) |
| **Customer** | `customer.demo@geopulse.local` | `Asha Verma` — 4 seeded bookings (`COMPLETED`, `PROVIDER_EN_ROUTE`, `IN_PROGRESS`, `REQUESTED`) |
| **Provider (Online 1)** | `provider.online1@geopulse.local` | `Bengaluru Rapid Plumbing & Electrical` (`VERIFIED`, `ONLINE`, `12.9716, 77.5946`) |
| **Provider (Online 2)** | `provider.online2@geopulse.local` | `Indiranagar Precision HVAC & Appliances` (`VERIFIED`, `ONLINE`, `12.9784, 77.6408`) |
| **Provider (Online 3)** | `provider.online3@geopulse.local` | `Koramangala Swift Roadside & Locksmith` (`VERIFIED`, `ONLINE`, `12.9352, 77.6245`) |
| **Provider (Offline)** | `provider.offline@geopulse.local` | `Jayanagar After-Hours Plumbing` (`VERIFIED`, `OFFLINE` — excluded from discovery) |
| **Provider (Pending)** | `provider.pending@geopulse.local` | `HSR Metro Electrical & HVAC` (`PENDING` — ready for Admin verification) |

### 5-Minute & 10-Minute Demo Walkthrough

See **[INTERVIEW_DEMO.md](INTERVIEW_DEMO.md)** for the full **5-minute** and **10-minute** interview scripts, multi-browser role switching (`Regular` vs `Incognito`), expected UI/API outputs, architecture deep-dive, and failure troubleshooting.

### Database Backup & Restore (Local PostgreSQL)

```powershell
# Create a timestamped SQL backup under backups/ (gitignored, non-overwriting)
.\scripts\backup-db.ps1

# Restore the latest local backup (interactive confirmation; add -Force to automate)
.\scripts\restore-db.ps1 -Latest
```

### Manual Component Startup (Alternative)

```powershell
Copy-Item infra/docker/.env.example infra/docker/.env
docker compose -f infra/docker/docker-compose.yml --env-file infra/docker/.env up -d
```

Containers started:
- `geopulse-postgres` (`postgres:16-alpine`, port `5432`)
- `geopulse-redis` (`redis:7-alpine`, port `6379`)
- `geopulse-kafka` (`apache/kafka:3.9.0` KRaft, port `9092`)
- `geopulse-kafka-init` (creates topics and exits `0`)

Optional profiles: `--profile ui` (Kafka UI on port `8085`) and `--profile observability` (OTel Collector, Prometheus, Grafana).

### 2. Run Backend (`services/api`)

```powershell
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21"
$env:DB_PASSWORD = "CHANGE_ME_LOCAL_DB_PASSWORD"
$env:JWT_SECRET = "CHANGE_ME_TO_A_LOCAL_DEV_JWT_SECRET_AT_LEAST_32_BYTES"
$env:BOOTSTRAP_ADMIN_EMAIL = "admin@geopulse.local"
$env:BOOTSTRAP_ADMIN_PASSWORD = "CHANGE_ME_LOCAL_ADMIN_PASSWORD"

cd services/api
.\mvnw.cmd -DskipTests package
java -jar target\api-0.1.0-SNAPSHOT.jar
```

Health check: `GET http://localhost:8080/actuator/health`

### 3. Run Frontend (`apps/web`)

```powershell
cd apps/web
npm install
npm run dev
```

Frontend serves on `http://localhost:5173` and proxies `/api` and `/ws` to `http://localhost:8080`.

### 4. Production Backend Docker Image Build

```powershell
docker build -f services/api/Dockerfile -t geopulse-api:local .
```

---

## Environment Variables

See root [.env.example](.env.example) and frontend [apps/web/.env.example](apps/web/.env.example) / [apps/web/.env.production.example](apps/web/.env.production.example).

### Backend (`services/api`)
| Variable | Required | Default / Example | Description |
| :--- | :--- | :--- | :--- |
| `SPRING_PROFILES_ACTIVE` | Prod | `prod` | Activates `application-prod.yml` |
| `PORT` / `APP_PORT` | No | `8080` | HTTP server port (`PORT` injected by Railway) |
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD`, `DB_SSLMODE` | Yes | `localhost`, `5432`, `geopulse` | PostgreSQL JDBC connection (`sslmode=prefer` in prod) |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD`, `REDIS_SSL` | Yes | `localhost`, `6379`, `false` | Redis connection and TLS toggle |
| `KAFKA_BOOTSTRAP_SERVERS` | Yes | `localhost:9092` | Kafka broker bootstrap addresses |
| `KAFKA_SECURITY_PROTOCOL`, `KAFKA_SASL_MECHANISM`, `SPRING_KAFKA_PROPERTIES_SASL_JAAS_CONFIG` | Managed Kafka | `PLAINTEXT` | SASL/SSL auth for Confluent Cloud / Redpanda / Upstash |
| `JWT_SECRET` | Yes | *(32+ random bytes)* | HMAC-SHA256 signing key |
| `CORS_ALLOWED_ORIGINS` | Yes in prod | `https://app.your-domain.com` | Allowed origins for CORS, WebSockets, and CSRF checks |
| `AUTH_COOKIE_SECURE`, `AUTH_COOKIE_SAME_SITE` | Prod | `true`, `Lax` | `HttpOnly` refresh cookie security attributes |
| `BOOTSTRAP_ADMIN_EMAIL`, `BOOTSTRAP_ADMIN_PASSWORD` | Optional | *(empty)* | Seeds initial `ADMIN` if none exists (password >= 12 chars) |
| `SWAGGER_ENABLED` | No | `false` in prod | Toggles Swagger UI / OpenAPI exposure |

### Frontend (`apps/web`)
| Variable | Local Default | Production Example | Description |
| :--- | :--- | :--- | :--- |
| `VITE_API_BASE_URL` | `/api/v1` | `https://api.your-domain.com/api/v1` | Backend REST API base URL |
| `VITE_WS_URL` | `ws(s)://<host>/ws` | `wss://api.your-domain.com/ws` | Backend STOMP WebSocket URL |
| `VITE_STALE_LOCATION_SECONDS` | `120` | `120` | UI stale GPS indicator threshold |

---

## Testing & Benchmark Results

### Automated Unit, Controller & Frontend Suites

#### Backend (`services/api`) — `96 tests passed, 0 failures, 0 skipped`
```powershell
cd services/api
.\mvnw.cmd test
```
Covers domain services, state machine transitions, idempotency, Geohash distance logic, Redis cache/rate-limiter/hot-geo fallback, Kafka outbox retry/backoff/consumer idempotency, WebSocket STOMP auth, and `@WebMvcTest` RBAC/CSRF/security header enforcement.

#### Frontend (`apps/web`) — `5 test files, 13 tests passed`, `tsc` & `vite build` green, `npm audit --omit=dev` 0 vulnerabilities
```powershell
cd apps/web
npm run typecheck
npm test
npm run build
```

### End-to-End Local Stack Verification (Manual / Scripted Harness)

Verified against local Docker Compose (`postgres:16-alpine`, `redis:7-alpine`, `apache/kafka:3.9.0` KRaft):
- **Redis Caching, Hot-Geo & Rate Limiting:** Category caching (`cache:categories:active`, TTL `600s`) and admin invalidation; provider Geohash bucket indexing (`geo:bucket:<catId>:<geohash5>`) and eviction on `OFFLINE`; login fixed-window rate limiting (`429 RATE_LIMIT_EXCEEDED` after 15 failed attempts/min); graceful fallback when Redis stops (`503` readiness while REST/DB fallback continues serving `200`) and automatic recovery.
- **Kafka Transactional Outbox & Idempotency:** Verified `outbox_events` (`PENDING -> PUBLISHED`) across admin verification (`geopulse.admin.events`) and booking lifecycle events (`geopulse.booking.events`), consumer group `geopulse-api-cg` commit (`LAG = 0`), in-app notification persistence (`/api/v1/notifications`), duplicate Kafka replay deduplication via `processed_events` (`ON CONFLICT DO NOTHING`), broker outage `RETRY -> FAILED` transitions with bounded `max.block.ms=5000` / `delivery.timeout.ms=5000`, and manual `POST /api/v1/admin/outbox/{eventId}/retry` recovery.

### Local Performance Benchmark (`grafana/k6` — Laptop Reference Only)

Executed with [`perf/k6/geopulse-mvp-load.js`](perf/k6/geopulse-mvp-load.js) against **local Windows laptop Spring Boot + Docker Compose** (`postgres`, `redis`, `kafka`) over a 30-second concurrent window. These numbers reflect local single-machine behavior under concurrent test load — **not production capacity guarantees**:

```powershell
docker run --rm --add-host=host.docker.internal:host-gateway `
  -v "${PWD}\perf\k6:/scripts:ro" `
  -e K6_BASE_URL=http://host.docker.internal:8080 `
  grafana/k6:latest run /scripts/geopulse-mvp-load.js
```

| Metric / Endpoint | Result (320 HTTP Requests, 36.8s) |
| :--- | :--- |
| **Throughput** | `8.70 req/s` (`243` iterations across 4 concurrent scenarios) |
| **Error Rate (`http_req_failed`)** | **`0.00%`** (`0 / 320` failures; `455 / 455` checks passed) |
| **Overall HTTP Latency** | `p50 = 80.72 ms` \| `p95 = 778.98 ms` \| `p99 = 1.23 s` |
| **`GET /api/v1/providers/nearby`** | `p50 = 78.62 ms` \| `p95 = 173.98 ms` \| `p99 = 222.79 ms` |
| **`PUT /api/v1/providers/me/location`** | `p50 = 93.62 ms` \| `p95 = 194.64 ms` \| `p99 = 249.13 ms` |
| **`POST /api/v1/bookings`** | `p50 = 102.33 ms` \| `p95 = 208.37 ms` \| `p99 = 247.91 ms` |
| **`POST /api/v1/auth/login` (BCrypt-12)** | `p50 = 768.61 ms` \| `p95 = 1.26 s` \| `p99 = 1.32 s` |

> [!NOTE]
> `POST /api/v1/auth/login` uses intentionally slow `BCryptPasswordEncoder(12)` hashing (~250–800ms on a single laptop CPU under concurrent load), which elevates overall aggregate `p95` while read/write dispatch endpoints stay under `210 ms` at `p95`.

---

## Deployment Instructions (Railway + Vercel)

### Backend on Railway (`railway.toml` + `services/api/Dockerfile`)
1. Create a Railway project and connect this repository with **Root Directory** set to `/` (repository root, the default). [`railway.toml`](railway.toml) sets **Dockerfile Path** to `services/api/Dockerfile` and probes `/actuator/health`.
2. Add Railway **PostgreSQL** and **Redis** services, and provision a managed **Kafka** cluster (e.g., Confluent Cloud, Redpanda Serverless, or Upstash Kafka) with the 5 topics from `infra/docker/docker-compose.yml`.
3. Configure Railway environment variables: `SPRING_PROFILES_ACTIVE=prod`, `DB_*`, `REDIS_*`, `KAFKA_*`, `JWT_SECRET` (32+ random bytes), `CORS_ALLOWED_ORIGINS`, `AUTH_COOKIE_SECURE=true`, `AUTH_COOKIE_SAME_SITE=Lax`, and `BOOTSTRAP_ADMIN_*`.

### Frontend on Vercel (`apps/web/vercel.json`)
1. Import the repository in Vercel with **Root Directory** set to `apps/web`.
2. `vercel.json` configures `npm run build` (`dist/`), SPA fallback rewrites (`/(.*) -> /index.html`), and security headers.
3. Set `VITE_API_BASE_URL` (`https://<api-domain>/api/v1`) and `VITE_WS_URL` (`wss://<api-domain>/ws`).

### Production HTTPS, Cookies, CORS, CSRF & WebSockets
- Serve frontend and API on subdomains sharing the same root domain (e.g., `app.example.com` and `api.example.com`) so `HttpOnly; Secure; SameSite=Lax` refresh cookies work across browsers. If using separate root domains (e.g., `*.vercel.app` + `*.up.railway.app`), set `AUTH_COOKIE_SAME_SITE=None` with `AUTH_COOKIE_SECURE=true`.
- `CORS_ALLOWED_ORIGINS` must match the exact frontend origin (`https://...`) because both Spring CORS, WebSocket `setAllowedOrigins`, and `AuthController` CSRF `Origin`/`Referer` validation enforce it.
- Note on multi-replica scaling: WebSocket STOMP currently uses Spring's single-node in-memory simple broker; add Redis Pub/Sub fan-out or an external STOMP relay before scaling `services/api` past 1 instance.

---

## Security Architecture

- Stateless JWT access tokens (`900s` TTL) stored only in browser memory + `HttpOnly` opaque refresh tokens (`604800s` TTL, SHA-256 hashed in DB) with rotation and reuse-detection family revocation.
- `BCryptPasswordEncoder(12)` password hashing.
- Method-level `@PreAuthorize` + URL security rules (`SecurityConfig`), participant ownership checks (`BookingService`, `LocationTrackingService`, `NotificationService`), CSRF `Origin`/`Referer` enforcement, strict response security headers (`X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: strict-origin-when-cross-origin`), forwarded client-IP handling delegated to Spring's `ForwardedHeaderFilter`, and public coordinate redaction.
- Parameterized JPA/native queries, Jakarta Bean Validation with RFC 7807 `ProblemDetail` errors, Redis fixed-window rate limiting, and production actuator exposure limited to `health,info` by default.
- Detailed specification: [docs/SECURITY.md](docs/SECURITY.md).

---

## Hosted Trial Notes & Known Limitations

- **Temporary Hosted Trial Deployment:** Vercel (`https://geopulse-neon-ten.vercel.app`) and Railway (`https://charming-bravery-production-db122af6.up.railway.app`) are a **temporary trial deployment**; Railway credits/uptime are not guaranteed long-term. Always treat the local `.\scripts\start-local.ps1` environment as the authoritative demo.
- **No Cloud Redis or Kafka on Railway Trial:** Managed Redis and Kafka are omitted from the free Railway environment; Railway runs with `KAFKA_LISTENER_AUTO_STARTUP=false` and PostgreSQL discovery/readiness fallback (`/actuator/health/liveness` returns `200`, while `/actuator/health` reports `503` without Redis). Complete Redis and Kafka behavior is verified locally via Docker Compose.
- **Single-Instance STOMP Broker:** WebSocket STOMP uses Spring's in-memory simple broker; horizontal scaling beyond 1 API instance requires adding Redis Pub/Sub or an external STOMP broker relay.
- **CI/CD & Test Scope:** Automated Maven (`@WebMvcTest`/unit) and Vitest suites run in GitHub Actions (`.github/workflows/ci.yml`), while full multi-container end-to-end REST/STOMP/Redis/Kafka workflows are verified via local Node/PowerShell integration harnesses; automated browser Playwright CI is deferred post-MVP.

---

## Screenshots (Capturing Local Demo Visuals)

No synthetic screenshots are checked into this repository. To capture verified screenshots from your running local demo (`http://localhost:5173`):
1. Start the stack with `.\scripts\start-local.ps1`.
2. Open two browser sessions (Regular browser window for Customer at `12.9716, 77.5946`; Incognito window for Provider or Admin).
3. Capture real frames using Windows Snipping Tool (`Win + Shift + S`) or Chrome DevTools (`Ctrl + Shift + P` -> `Capture full size screenshot`) covering:
   - Customer nearby Leaflet map search showing the 3 verified `ONLINE` markers
   - Customer `Live Tracking · GP-DEMO-0002` map receiving live WebSocket STOMP updates
   - Provider Console (`ONLINE` GPS sharing + `IN_PROGRESS` / `COMPLETED` controls)
   - Admin Console (`Pending Providers` verification + `Analytics` & `Audit Logs` tabs)
