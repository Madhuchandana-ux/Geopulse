# GeoPulse

**Real-Time Location Discovery & Intelligent Local Service Dispatch Platform**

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

```mermaid
flowchart LR
    Web["React + TypeScript + Leaflet SPA<br/>(apps/web)"] -->|HTTPS REST /api/v1| Api["Spring Boot 3.5 Modular Monolith<br/>(services/api)"]
    Web -->|WSS STOMP /ws| Api

    Api -->|JPA + Flyway V1-V7| Pg[("PostgreSQL 16<br/>Users, Providers, Bookings,<br/>Outbox, Notifications, Audits")]
    Api -->|Hot Geo, Cache, Rate Limit| Redis[("Redis 7")]
    Api -->|OutboxRelayScheduler<br/>ProducerRecord + Headers| Kafka[("Apache Kafka 3.9 KRaft")]
    Kafka -->|NotificationEventConsumer<br/>processed_events Idempotency| Api
```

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

## Local Setup & Docker Startup

### 1. Start Infrastructure (PostgreSQL, Redis, Kafka)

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

## Testing Instructions

### Backend (`services/api`)
```powershell
cd services/api
.\mvnw.cmd test
```

### Frontend (`apps/web`)
```powershell
cd apps/web
npm run typecheck
npm test
npm run build
```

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
- Method-level `@PreAuthorize` + URL security rules (`SecurityConfig`), participant ownership checks (`BookingService`, `LocationTrackingService`, `NotificationService`), and public coordinate redaction.
- Parameterized JPA/native queries, Jakarta Bean Validation with RFC 7807 `ProblemDetail` errors, and Redis fixed-window rate limiting.
- Detailed specification: [docs/SECURITY.md](docs/SECURITY.md).
