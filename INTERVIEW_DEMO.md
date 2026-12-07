# GeoPulse — Interview Demo Playbook

This guide runs **100% locally** on Windows (`D:\GeoPulse`) using Docker Compose (`PostgreSQL 16`, `Redis 7`, `Apache Kafka 3.9 KRaft`), Spring Boot (`default,demo` profile), and React + Vite (`http://localhost:5173`). It requires **zero Railway subscription or external cloud database/Redis/Kafka**.

---

## Pre-Flight Checklist (2 Minutes Before Interview)

```powershell
cd D:\GeoPulse

# 1. Start infrastructure, idempotent local demo seeding, backend (8080), and frontend (5173)
.\scripts\start-local.ps1

# 2. Retrieve your locally generated demo password privately (stored in gitignored .env.local)
Select-String -Path .env.local -Pattern "GEOPULSE_DEMO_PASSWORD|BOOTSTRAP_ADMIN"
```

Verify local health & API docs:
- **Frontend App:** `http://localhost:5173` (routes `/api/v1` and `/ws` through Vite proxy to `http://localhost:8080`)
- **Actuator Health:** `http://localhost:8080/actuator/health` (`{"status":"UP"}`)
- **Swagger UI:** `http://localhost:8080/swagger-ui.html`
- **OpenAPI JSON:** `http://localhost:8080/v3/api-docs`

---

## Browser Session & Role Switching Instructions

GeoPulse stores short-lived JWT access tokens in browser memory (`apps/web/src/api/client.ts`) and rotates `HttpOnly` refresh cookies (`geopulse_refresh_token`, `Path=/api/v1/auth`). Logging in as two accounts in normal tabs of the **same** browser session overwrites the shared refresh cookie.

Use **two isolated browser sessions**:
- **Window A (Regular Chrome/Edge):** Customer (`customer.demo@geopulse.local`)
- **Window B (Incognito / InPrivate Window):** Provider (`provider.online1@geopulse.local`, `provider.online2@geopulse.local`, or `provider.online3@geopulse.local`), then sign out and log in as **Admin** (`admin@geopulse.local`).

---

## Seeded Local Demo Dataset (`DemoDataSeeder`, `@Profile("demo & !prod")`)

All demo users share `GEOPULSE_DEMO_PASSWORD` from `.env.local` (existing local `admin@geopulse.local` accounts are reused cleanly without overwriting passwords):

- **Admin:** `admin@geopulse.local`
- **Customer:** `customer.demo@geopulse.local` (*Asha Verma*)
- **Online Verified Providers (discoverable around `12.9716, 77.5946`):**
  - `provider.online1@geopulse.local` — *Bengaluru Rapid Plumbing & Electrical* (`12.9716, 77.5946`, Plumbing & Electrical)
  - `provider.online2@geopulse.local` — *Indiranagar Precision HVAC & Appliances* (`12.9784, 77.6408`, HVAC & Cooling, Appliance Repair, Plumbing)
  - `provider.online3@geopulse.local` — *Koramangala Swift Roadside & Locksmith* (`12.9352, 77.6245`, Roadside Assistance, Locksmith, Electrical)
- **Offline Verified Provider (filtered out of live discovery):** `provider.offline@geopulse.local` (*Jayanagar After-Hours Plumbing*, `OFFLINE`)
- **Pending Provider (ready for manual Admin approval):** `provider.pending@geopulse.local` (*HSR Metro Electrical & HVAC*, `PENDING`)
- **Pre-Seeded Bookings (Idempotent):**
  - `GP-DEMO-0001` (`COMPLETED`) — Plumbing with `provider.online1`
  - `GP-DEMO-0002` (`PROVIDER_EN_ROUTE`) — Electrical with `provider.online3` (live-trackable immediately)
  - `GP-DEMO-0003` (`REQUESTED`) — HVAC & Cooling with `provider.online2` (pending in Incoming Requests)
  - `GP-DEMO-0004` (`IN_PROGRESS`) — Appliance Repair with `provider.online2` (active service ready for live completion)

---

## 5-Minute Executive Demo Script

1. **0:00 – 1:00 | Nearby Geohash Search (`Window A` — Customer)**
   - Log in at `http://localhost:5173/login` as `customer.demo@geopulse.local`.
   - On `/customer`, leave coordinates `12.9716, 77.5946`, radius `10 km`, select **Plumbing**, and click **Search Nearby**.
   - **Expected Output:** Leaflet map + ranked results show `VERIFIED` + `ONLINE` matching providers (`Bengaluru Rapid Plumbing & Electrical`, `Indiranagar Precision HVAC & Appliances`) sorted by Haversine distance, while excluding `OFFLINE` (`Jayanagar After-Hours Plumbing`) and `PENDING` (`HSR Metro Electrical & HVAC`). Open provider details modal (`GET /api/v1/providers/{id}`) and point out public coordinate redaction before booking.
2. **1:00 – 2:30 | Idempotent Booking & Provider Acceptance (`Window A -> Window B`)**
   - In **Window A**, click **Book Now** on *Bengaluru Rapid Plumbing & Electrical*, enter address (`201 MG Road, Bengaluru`), submit (`POST /api/v1/bookings` with `Idempotency-Key`).
   - In **Window B (Incognito)**, sign in at `http://localhost:5173/login` as `provider.online1@geopulse.local`. Open **Incoming Requests**, click **Accept**, then click **En Route** (`PROVIDER_EN_ROUTE`).
   - **Expected Output:** Customer Notification Bell updates with `Booking Accepted` / `Provider En Route` notifications generated asynchronously via transactional outbox -> Kafka -> consumer.
3. **2:30 – 4:00 | Live WebSocket STOMP Tracking & Completion (`Window A + Window B`)**
   - In **Window A**, click **Track Live** on the `PROVIDER_EN_ROUTE` booking (`GP-DEMO-0002` or the newly accepted booking) and point out `WS: connected`.
   - In **Window B** (logged in as `provider.online1` for the new booking, or `provider.online3` for `GP-DEMO-0002`), adjust coordinates by `+0.002` and click **Send GPS Ping** (`PUT /api/v1/providers/me/location` + STOMP broadcast). Advance status **Start Job** (`IN_PROGRESS`) -> **Complete Job** (`COMPLETED`).
   - **Expected Output:** Customer's Leaflet pin moves live over `/topic/bookings/{bookingId}/tracking`; once `COMPLETED`, live tracking disables (`BOOKING_NOT_TRACKABLE` / inactive state). Press `F5` in Window A to prove `HttpOnly` refresh cookie restores session cleanly and persisted booking states remain in PostgreSQL.
4. **4:00 – 5:00 | Admin Governance & Auditability (`Window B` — Admin)**
   - Log out of Window B and sign in as `admin@geopulse.local` (`/admin`).
   - Show **Analytics Overview KPIs**, open **Providers** -> approve `HSR Metro Electrical & HVAC` (`PENDING -> VERIFIED`), inspect **Users**, **Bookings**, **Failed Outbox**, and **Audit Logs** (`PROVIDER_VERIFICATION_UPDATED`).

---

## 10-Minute Engineering Deep-Dive Script

Run Steps 1–4 above in the first 5 minutes, then walk through infrastructure internals and resilience from `5:00 – 10:00`:

5. **5:00 – 6:30 | Swagger UI, Booking Timeline & Idempotency Replay**
   - Open `http://localhost:8080/swagger-ui.html` and highlight RFC 7807 `ProblemDetail` responses.
   - Open the `Booking Timeline` modal on `GP-DEMO-0001` (`COMPLETED`) to show `booking_status_history` transitions (`REQUESTED -> ACCEPTED -> PROVIDER_EN_ROUTE -> IN_PROGRESS -> COMPLETED`).
   - Explain `Idempotency-Key` SHA-256 hashing (`BookingService.createBooking`): identical retries replay cached response without creating a second booking; payload mismatch with the same key returns `409 IDEMPOTENCY_KEY_CONFLICT`.
6. **6:30 – 8:00 | Redis Caching, Rate Limiting & Graceful Outage Fallback**
   ```powershell
   docker exec geopulse-redis redis-cli KEYS "*"
   docker stop geopulse-redis
   Invoke-RestMethod http://localhost:8080/api/v1/categories | Select-Object -First 2 name
   docker start geopulse-redis
   ```
   - Demonstrate live category (`cache:categories:active`) and Geohash bucket (`geo:bucket:*`, `geo:provider:loc:*`) keys, then stop Redis to prove API categories and discovery fall back seamlessly to PostgreSQL (`200`), and recover when Redis restarts.
7. **8:00 – 9:30 | Kafka Transactional Outbox & Consumer Idempotency**
   ```powershell
   docker exec geopulse-kafka /opt/kafka/bin/kafka-consumer-groups.sh `
     --bootstrap-server localhost:9092 --describe --group geopulse-api-cg
   ```
   - Show committed offsets at `LAG = 0` on `geopulse.booking.events` and `geopulse.admin.events`, explain `outbox_events` (`PENDING -> RETRY -> PUBLISHED -> FAILED`) and manual `/api/v1/admin/outbox/{eventId}/retry`, and explain `processed_events` (`INSERT ... ON CONFLICT DO NOTHING`) duplicate protection.
8. **9:30 – 10:00 | Non-Destructive Shutdown & Database Backup**
   ```powershell
   .\scripts\backup-db.ps1
   .\scripts\stop-local.ps1
   ```

---

## Deep Technical Explanations (Codebase-Grounded)

- **Architecture:** Modular monolith (`services/api`) organized by domain package (`identity`, `provider`, `booking`, `location`, `notification`, `admin`, `common`) with PostgreSQL 16 + Flyway (`V1`–`V7`) as ACID system of record and `apps/web` SPA communicating over Vite proxy (`/api/v1` and `/ws`).
- **Database & Redis:** `CacheService` caches active categories (`cache:categories:active`, 600s TTL, evicted by `AdminService` on category create/update) and `RateLimiterService` enforces Redis fixed-window limits (`10/min` register, `15/min` per-IP+email login, `60/min` nearby search, `20/min` booking create, `120/min` provider GPS pings) — both catch Redis exceptions and degrade cleanly without taking down HTTP APIs.
- **Kafka Transactional Outbox:** Domain changes commit `OutboxEventEntity` inside the database transaction (`OutboxService`). `OutboxRelayScheduler` polls `PENDING`/`RETRY` rows (`1000ms`), sends `ProducerRecord` with `X-Event-Id`, `X-Event-Type`, `X-Aggregate-Type`, and `X-Aggregate-Id` headers under bounded timeouts (`max.block.ms=5000`, `delivery.timeout.ms=5000`), records non-null error summaries on timeout/failure with exponential backoff up to `maxRetries` (5) -> `FAILED`, and supports admin requeue (`POST /api/v1/admin/outbox/{eventId}/retry`). `NotificationEventConsumer` claims `(event_id, consumer_group)` in `processed_events` (`ON CONFLICT DO NOTHING`) before inserting `notifications`.
- **Geohash & Haversine:** `GeohashUtil` encodes GPS coordinates to precision 4/5/6/7 Base32 cells and expands queries to the center cell + 8 neighbors (`neighbors`). `ProviderDiscoveryService` queries `ProviderHotGeoCache` Redis Sets (`geo:bucket:<catId>:<prefix>`) and falls back to PostgreSQL (`SUBSTRING(active_geohash, 1, :prefixLen) IN :prefixes`) when Redis misses or is offline, then ranks exact `Haversine` distance (`GeoDistanceUtil`) inside `Math.min(radius, provider.serviceRadiusKm)`.
- **Security & Authorization:** Passwords hashed with `BCryptPasswordEncoder(12)`. Short-lived HMAC-SHA256 JWTs stay in React memory; opaque refresh tokens live in `HttpOnly` cookies (SHA-256 hashed in `refresh_tokens`), rotate on use, and revoke the entire `family_id` on reuse (`@Transactional(noRollbackFor = UnauthorizedException.class)`). Both HTTP (`SecurityConfig`, `@PreAuthorize`) and WebSockets (`StompAuthChannelInterceptor` enforcing `CONNECT` JWT/active user, `PROVIDER` role on `SEND /app/provider.location`, and booking participant check on `SUBSCRIBE /topic/bookings/{bookingId}/tracking`) validate identity and ownership. Browser CSRF on `/refresh` and `/logout` is enforced via `CorsFilter` + `Origin`/`Referer` checks; forwarded IP relies strictly on Spring's `ForwardedHeaderFilter` (`request.getRemoteAddr()`); production actuator omits `/actuator/prometheus`.
- **Idempotency & Concurrency:** `POST /api/v1/bookings` requires `Idempotency-Key`, hashes canonicalized payloads with SHA-256 (`idempotency_keys`), replays cached `201` responses for identical retries, rejects mismatched payloads with `409 IDEMPOTENCY_KEY_CONFLICT`, guards duplicate active bookings in DB, and protects booking state transitions and provider profiles with JPA `@Version` optimistic locking.
- **Known Limitations:** WebSocket STOMP uses Spring's single-node in-memory simple broker (requires Redis Pub/Sub or external STOMP relay for multi-replica scaling); free Railway trial hosting omits managed Redis and Kafka (full Redis/Kafka verified locally); OpenStreetMap basemap PNG tiles require internet unless cached locally.

---

## Troubleshooting Guide

| Failure Scenario | Likely Cause & Exact Recovery Action |
| :--- | :--- |
| **1. Docker not running** | `start-local.ps1` reports Docker daemon unavailable. Open Docker Desktop, wait until Linux engine reports ready, verify `docker info` exits `0`, and re-run `.\scripts\start-local.ps1`. |
| **2. Port already in use (`5173`, `8080`, `5432`, `6379`, `9092`)** | Previous GeoPulse process or conflicting service holds the port. Run `.\scripts\stop-local.ps1` first; if another app holds `8080`, change `APP_PORT` in `.env.local` (Vite proxy reads it automatically). |
| **3. Backend not starting** | Inspect `D:\GeoPulse\.geopulse-local\backend.out.log` and `backend.err.log`. Common causes: JDK < 21 (`JAVA_HOME` must point to JDK 21) or `DB_PASSWORD` mismatch in existing volume vs `infra/docker/.env`. |
| **4. PostgreSQL connection errors** | Verify `docker ps` shows `geopulse-postgres (healthy)` and `infra/docker/.env` matches the initialized volume password. Do **not** run `down -v`; check `docker logs geopulse-postgres`. |
| **5. Redis unavailable** | `/actuator/health` reports `503` while REST/PostgreSQL fallback continues serving categories, nearby search, and bookings (`RateLimiterService`, `CacheService`, and `ProviderHotGeoCache` log warnings and fall back cleanly). Restart via `docker start geopulse-redis`. |
| **6. Kafka unavailable** | Outbox events transition `PENDING -> RETRY -> FAILED` cleanly after `maxRetries` (~5s per timeout attempt via `max.block.ms=5000`) while REST requests still return `200`/`201`. Restart `docker start geopulse-kafka`, verify `docker logs geopulse-kafka`, and use Admin -> **Failed Outbox** -> **Retry Event** (`POST /api/v1/admin/outbox/{id}/retry`). |
| **7. Frontend API errors (`404`/`500`/connection refused)** | Ensure you open `http://localhost:5173` (not `file://`), confirm backend `http://localhost:8080/actuator/health` is `UP`, and verify `.\scripts\start-local.ps1` started Vite with `/api/v1` proxy (`VITE_API_PROXY_TARGET`). |
| **8. Login & refresh-cookie issues (`401`/`403`)** | Ensure Window A (Customer) and Window B (Provider/Admin) use separate browser profiles/Incognito so `geopulse_refresh_token` cookies don't overwrite each other; ensure you visit `http://localhost:5173` (matching `CORS_ALLOWED_ORIGINS`); if tripped `429 RATE_LIMIT_EXCEEDED` after 15 failed logins, wait 60s. |
| **9. WebSocket connection errors (`WS: disconnected`/`error`)** | Confirm booking status is trackable (`ACCEPTED`, `PROVIDER_EN_ROUTE`, or `IN_PROGRESS`), confirm `http://localhost:5173` routes `/ws` proxy to `http://localhost:8080/ws`, check user is booking participant/ADMIN, and verify JWT has not expired (`beforeConnect` auto-refreshes via cookie). |
