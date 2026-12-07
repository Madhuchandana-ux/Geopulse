# GeoPulse — Interview Demo Playbook

This guide runs **100% locally** on Windows (`D:\GeoPulse`) using Docker Compose (`PostgreSQL 16`, `Redis 7`, `Apache Kafka 3.9 KRaft`), Spring Boot (`default,demo` profile), and Vite React. It requires **zero external cloud services or Railway trial credits**.

---

## Pre-Flight Checklist (2 Minutes Before Interview)

```powershell
cd D:\GeoPulse

# 1. Start infrastructure, local demo seeding, backend (8080), and frontend (5173)
.\scripts\start-local.ps1

# 2. Retrieve your local demo password safely (stored in gitignored .env.local)
Select-String -Path .env.local -Pattern "GEOPULSE_DEMO_PASSWORD|BOOTSTRAP_ADMIN"
```

Verify both URLs respond cleanly:
- **App:** `http://localhost:5173`
- **Swagger UI:** `http://localhost:8080/swagger-ui.html`
- **Actuator Health:** `http://localhost:8080/actuator/health` (`{"status":"UP"}`)

---

## Browser Session & Role Switching Setup

GeoPulse stores short-lived JWT access tokens in browser memory and rotates `HttpOnly` refresh cookies scoped to the browser cookie jar (`/api/v1/auth`). Logging in as two roles in normal tabs of the **same** browser session overwrites the shared refresh cookie.

Always use **two isolated browser sessions**:
- **Window A (Regular Chrome/Edge):** Customer (`customer.demo@geopulse.local`)
- **Window B (Incognito / InPrivate):** Provider (`provider.online2@geopulse.local` or `provider.online3@geopulse.local`), then sign out and sign in as **Admin** (`admin@geopulse.local`) at the end of the demo.

---

## Seeded Local Demo Dataset

All accounts use the local password stored in `.env.local` (`GEOPULSE_DEMO_PASSWORD`).

- **Admin:** `admin@geopulse.local`
- **Customer:** `customer.demo@geopulse.local` (`Asha Verma`) — pre-seeded with `GP-DEMO-0001` (`COMPLETED`), `GP-DEMO-0002` (`PROVIDER_EN_ROUTE`, live-trackable immediately), and `GP-DEMO-0003` (`REQUESTED`).
- **Online Verified Providers (discoverable around `12.9716, 77.5946`):**
  - `provider.online1@geopulse.local` — *Bengaluru Rapid Plumbing & Electrical* (`12.9716, 77.5946`)
  - `provider.online2@geopulse.local` — *Indiranagar Precision HVAC & Appliances* (`12.9784, 77.6408`)
  - `provider.online3@geopulse.local` — *Koramangala Swift Roadside & Locksmith* (`12.9352, 77.6245`)
- **Offline Verified Provider (filtered out of discovery):** `provider.offline@geopulse.local`
- **Pending Provider (ready for Admin verification):** `provider.pending@geopulse.local`

---

## 5-Minute Executive Demo Script

1. **0:00 – 1:00 | Sign In & Nearby Geospatial Search (Window A — Customer)**
   - Log in as `customer.demo@geopulse.local` on `/login`.
   - On **Customer Dispatch** (`/customer`), keep center `12.9716, 77.5946`, radius `10 km`, select **Plumbing** or **Electrical**, and click **Search Nearby**.
   - **Expected Output:** Leaflet map + ranked list displays `VERIFIED` + `ONLINE` providers sorted by Haversine distance (`Bengaluru Rapid Plumbing & Electrical`, etc.) while excluding `provider.offline@geopulse.local` and `provider.pending@geopulse.local`. Live provider coordinates are fetched/cached via Geohash 9-cell lookup (`geo:bucket:<catId>:<geohash>`).
2. **1:00 – 2:30 | Idempotent Booking & Provider Acceptance (Window A -> Window B)**
   - In **Window A**, click **Book Now** on *Bengaluru Rapid Plumbing & Electrical*, fill a service address, and submit (`POST /api/v1/bookings` with `Idempotency-Key` header). Note the created reference code.
   - In **Window B (Incognito)**, log in as `provider.online1@geopulse.local`. Locate the new booking under **Incoming Requests** and click **Accept**, then transition to **En Route**.
   - **Expected Output:** Transactional outbox records `BOOKING_CREATED` and `BOOKING_ACCEPTED`, `OutboxRelayScheduler` publishes to Kafka `geopulse.booking.events`, and `NotificationEventConsumer` writes in-app notifications visible on Window A's notification bell.
3. **2:30 – 4:00 | Authenticated WebSocket Live Tracking (Window A + Window B)**
   - In **Window A**, click **Track Live** on the `PROVIDER_EN_ROUTE` booking (`GP-DEMO-0002` or the newly accepted booking). Note badge `WS: connected`.
   - In **Window B** (matching `provider.online3@geopulse.local` for `GP-DEMO-0002` or `provider.online1@geopulse.local` for the new booking), slightly adjust Latitude/Longitude (e.g. `+0.002`) and click **Send GPS Ping** (`PUT /api/v1/providers/me/location`). Advance status to **Start Job** (`IN_PROGRESS`) and **Complete Job** (`COMPLETED`).
   - **Expected Output:** Window A's Leaflet map pin moves immediately over STOMP `/topic/bookings/{bookingId}/tracking`, coordinates update in the footer, and completion stops active tracking cleanly (`BOOKING_NOT_TRACKABLE` / inactive state). Refresh Window A (`F5`) — session silently restores via `HttpOnly` refresh cookie rotation and booking state persists.
4. **4:00 – 5:00 | Admin Verification & Audit Trail (Window B — Admin)**
   - Log out of Window B and sign in as `admin@geopulse.local` (`/admin`).
   - Click **Approve** on `HSR Metro Electrical & HVAC` (`PENDING`), inspect **Analytics KPIs**, **Categories**, and switch to **Audit Logs** to show the immutable `PROVIDER_VERIFICATION_UPDATED` record.

---

## 10-Minute Deep-Dive Script (Everything Above + Infra Resilience)

Run Steps 1–4 above, then demonstrate the distributed systems internals in **5:00 – 10:00**:

5. **5:00 – 6:30 | Swagger UI & Idempotency Replay Proof**
   - Open `http://localhost:8080/swagger-ui.html` and explain the RFC 7807 `ProblemDetail` contract (`errorCode`, `traceId`, `timestamp`, `violations`).
   - Highlight `GP-DEMO-0001` (`COMPLETED`) booking timeline modal in Window A (`booking_status_history` audit trail) and explain SHA-256 request hashing on `Idempotency-Key` (`409 IDEMPOTENCY_KEY_CONFLICT` if reused with different payload).
6. **6:30 – 8:00 | Redis Caching, Hot-Geo & Graceful Outage Fallback**
   ```powershell
   # Show live Redis keys (categories cache + Geohash buckets)
   docker exec geopulse-redis redis-cli KEYS "*"

   # Simulate Redis outage -> API & search continue working via PostgreSQL fallback
   docker stop geopulse-redis
   Invoke-RestMethod http://localhost:8080/api/v1/categories | Select-Object -First 2 name
   docker start geopulse-redis
   ```
7. **8:00 – 9:30 | Kafka Outbox, Consumer Groups & Zero-Lag Verification**
   ```powershell
   docker exec geopulse-kafka /opt/kafka/bin/kafka-consumer-groups.sh `
     --bootstrap-server localhost:9092 --describe --group geopulse-api-cg
   ```
   - Point out `processed_events` (`INSERT ... ON CONFLICT DO NOTHING`) guaranteeing idempotent consumer delivery, plus `/api/v1/admin/outbox/failed` and `/retry` for dead-letter recovery after broker outages.
8. **9:30 – 10:00 | Shutdown & Timestamped Backup**
   ```powershell
   .\scripts\backup-db.ps1
   .\scripts\stop-local.ps1
   ```

---

## Troubleshooting

| Symptom | Root Cause & Fix |
| :--- | :--- |
| **`Docker Desktop is not running`** | Start Docker Desktop and wait until engine icon shows green, then run `.\scripts\start-local.ps1`. |
| **Port `8080` or `5173` already in use** | Run `.\scripts\stop-local.ps1` first to close prior tracked backend/frontend processes cleanly. |
| **No nearby providers returned** | Check that `GEOPULSE_DEMO_PASSWORD` exists in `.env.local` and category matches (`Plumbing`, `Electrical`, `HVAC`, etc.). Re-run `.\scripts\start-local.ps1` to refresh `ONLINE` demo provider timestamps & Redis Geohash buckets. |
| **`WS: disconnected` or `WS: error` on live tracking** | Ensure backend is up on `localhost:8080`, access frontend via `http://localhost:5173` (matching `CORS_ALLOWED_ORIGINS`), and verify the booking status is trackable (`ACCEPTED`, `PROVIDER_EN_ROUTE`, or `IN_PROGRESS`). |
| **`429 Too Many Requests` on login** | `RateLimiterService` limits failed logins to `15/min` per IP+email. Wait 60s or inspect/clear Redis test window if needed (`docker exec geopulse-redis redis-cli KEYS "rl:*"`). |
| **Page refresh logs out** | Make sure you are not mixing Customer + Provider logins in the same non-incognito Chrome profile (overwriting the single `geopulse_refresh_token` cookie). |

---

## Core Architecture Explanation (1-Minute Pitch)

- **Modular Monolith (`services/api`):** Cleanly separated domain modules (`identity`, `provider`, `booking`, `location`, `notification`, `admin`, `common`) backed by PostgreSQL (`Flyway V1–V7`) as the single source of truth, making transactions ACID while preserving async domain boundaries.
- **Geohash Discovery:** Encodes provider GPS pings (`GeohashUtil`) into precision 4/5/6 Base32 buckets stored in Redis Sets (`geo:bucket:<catId>:<hash>`) alongside provider hashes (`geo:provider:loc:<id>`), expanding to the center + 8 neighbors (9-cell query) and filtering exact radius via Haversine — falling back automatically to PostgreSQL if Redis is down.
- **Reliability & Consistency:** Booking creation uses SHA-256 `Idempotency-Key` records + `@Version` optimistic locking; domain events commit atomically into `outbox_events` and are published asynchronously by `OutboxRelayScheduler` to Kafka (`geopulse.booking.events`, `geopulse.admin.events`) with exponential backoff + admin manual retry, and deduplicated in `NotificationEventConsumer` via `processed_events`.
- **Real-Time & Security:** Short-lived memory JWT + rotating `HttpOnly` refresh cookies (reuse revokes the entire token family), CORS/CSRF `Origin`/`Referer` enforcement, role + booking-participant checks at both HTTP and STOMP `CONNECT`/`SUBSCRIBE`/`SEND` frames.

---

## Likely Interviewer Questions & Concise Answers

1. **Why a modular monolith instead of microservices for MVP?**
   Local service dispatch needs strong ACID consistency across bookings, idempotency keys, status history, and transactional outbox writes without distributed two-phase commit overhead. Package boundaries + Kafka outbox topics allow extracting `location` or `notification` into standalone services later with minimal refactoring.
2. **Why Geohash + Redis Sets instead of calling PostGIS or Redis `GEOSEARCH` on every request?**
   Pure Base32 Geohash prefix matching in Redis Sets (`geo:bucket:<catId>:<hash>`) lets the exact same 9-cell algorithm work identically in Redis (hot cache with TTL eviction) and PostgreSQL (`SUBSTRING(active_geohash, 1, :prefixLen) IN :prefixes`) as an automatic fallback when Redis is unavailable.
3. **How do you prevent double bookings or lost notifications if the network retries or Kafka goes down?**
   Booking creation requires an `Idempotency-Key` hashed (SHA-256) against the canonical payload (`409` on payload mismatch, cached response replay on retry) plus JPA `@Version` optimistic locking. Events are committed inside the same DB transaction to `outbox_events`; if Kafka is down, retries run with exponential backoff (`max.block.ms=5000`, `delivery.timeout.ms=5000`) up to `maxRetries`, transition to `FAILED`, and can be replayed via `/api/v1/admin/outbox/{id}/retry`. On the consumer side, `processed_events` (`ON CONFLICT DO NOTHING`) ensures exactly-once side-effect execution.
4. **How is WebSocket tracking authorized so any logged-in user can't spy on someone else's provider?**
   `StompAuthChannelInterceptor` validates the Bearer JWT + user `ACTIVE` status + role on `CONNECT`, restricts `SEND /app/provider.location` to `PROVIDER` accounts, and on `SUBSCRIBE /topic/bookings/{bookingId}/tracking` verifies the caller is the customer or assigned provider of that booking (or an `ADMIN`) AND that the booking is currently in a trackable state (`ACCEPTED`, `PROVIDER_EN_ROUTE`, `IN_PROGRESS`).
5. **What breaks first at scale, and what would you evolve next?**
   Currently WebSocket STOMP uses Spring's single-node in-memory simple broker, and `OutboxRelayScheduler` uses polling. Beyond 1 API instance, I would add Redis Pub/Sub / external STOMP broker relay (RabbitMQ/ActiveMQ) so customer WebSocket subscribers receive pings regardless of which API replica received the provider's frame, add DB partitioning on `provider_location_history`, and switch outbox capture to Debezium CDC at very high write volume.
