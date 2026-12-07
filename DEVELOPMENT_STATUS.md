# GeoPulse — Development Status

**Last Updated:** 2026-12-07  
**Current Phase:** Interview-Demo Ready (100% Local Startup/Shutdown, Idempotent Demo Seeding, Backup/Restore, Verified Full Stack)

---

## 1. Environment & Toolchain Inventory

| Tool | Status | Details |
| :--- | :--- | :--- |
| **Java 21 (Temurin)** | Available | Installed at `C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot` (`21.0.13.1`). |
| **Maven (Wrapper)** | Available in `services/api` | `services/api/mvnw.cmd` (`Apache Maven 3.10.2`), builds executable JAR (`api-0.1.0-SNAPSHOT.jar`). |
| **Node.js & npm** | Available | Node `v26.14.0`, npm `11.21.3`. |
| **Docker & Compose CLI** | Running & Healthy | `geopulse-postgres` (`postgres:16-alpine`), `geopulse-redis` (`redis:7-alpine`), `geopulse-kafka` (`apache/kafka:3.9.0`), `geopulse-kafka-init` (`Exited 0`). Image `geopulse-api:local` built and smoke-tested. |
| **k6 Load Runner (`grafana/k6`)** | Available via Docker | `grafana/k6:latest` executed locally against `perf/k6/geopulse-mvp-load.js`. |
| **Hosted Infrastructure** | Online | Railway backend (`https://charming-bravery-production-db122af6.up.railway.app`) + PostgreSQL 18.7; Vercel frontend (`https://geopulse-neon-ten.vercel.app`). |

---

## 2. Completed Engineering Phases

- [x] **Local Demo Readiness Automation:** Created Windows PowerShell [start-local.ps1](scripts/start-local.ps1), [stop-local.ps1](scripts/stop-local.ps1), [backup-db.ps1](scripts/backup-db.ps1), and [restore-db.ps1](scripts/restore-db.ps1) for cloud-free local operation while preserving persistent database volumes.
- [x] **Idempotent Interview Demo Seeding (`demo & !prod`):** Added `DemoDataSeeder` + `DemoDataSeederTest` seeding 1 Customer, 3 Online Verified providers, 1 Offline Verified provider, 1 Pending provider, Admin reuse, 4 bookings (`COMPLETED`, `PROVIDER_EN_ROUTE`, `IN_PROGRESS`, `REQUESTED`), history, notifications, audit log, and Redis Geohash bucket sync without touching `prod`.
- [x] **Frontend Reliability States:** Added session-restore loading state in `App.tsx`, error state in `NotificationBell.tsx`, WS disconnected/reconnecting notice in `LiveTrackingPanel.tsx`, and tab loading/empty states in `AdminDashboardPage.tsx`.
- [x] **Interview Playbook & Docs:** Created [INTERVIEW_DEMO.md](INTERVIEW_DEMO.md) (5-min & 10-min scripts, Incognito role-switching guide, troubleshooting, Q&A) and updated [README.md](README.md).
- [x] **Redis & Kafka Resilience:** Verified Redis cache hit/miss/TTL/invalidation, hot-geo eviction, `429` rate limiting, Redis outage fallback, Kafka outbox `PENDING -> RETRY -> FAILED -> admin retry -> PUBLISHED`, and `processed_events` deduplication.
- [x] **Security & CI/CD:** Hardened forwarded IP resolution, CSRF `Referer` checks, `prod` actuator exposure, and response security headers (`nosniff`, `DENY`, `strict-origin-when-cross-origin`); verified `npm audit --omit=dev` (0 vulnerabilities) and green GitHub Actions CI.

---

## 3. Verification Metrics

- **Backend Unit & WebMvc Suite (`services/api`):** `mvnw.cmd test` — **96 tests run, 0 failures, 0 errors, 0 skipped** across 23 test classes.
- **Frontend (`apps/web`):** `npm run typecheck` passed, `npm test` passed (**5 test files, 13 tests passed**), `npm run build` passed, `npm audit --omit=dev` reported **0 vulnerabilities**.
- **k6 Local Benchmark (`perf/k6/geopulse-mvp-load.js`):**
  - Throughput: `8.70 req/s` (`320` requests, `0.00%` error rate, `455/455` checks passed)
  - Overall latency: `p50 = 80.72 ms`, `p95 = 778.98 ms` (includes `BCrypt-12` login), `p99 = 1.23 s`
  - Nearby discovery (`GET /providers/nearby`): `p50 = 78.62 ms`, `p95 = 173.98 ms`, `p99 = 222.79 ms`
  - Location updates (`PUT /providers/me/location`): `p50 = 93.62 ms`, `p95 = 194.64 ms`, `p99 = 249.13 ms`
  - Booking creation (`POST /bookings`): `p50 = 102.33 ms`, `p95 = 208.37 ms`, `p99 = 247.91 ms`
  - Auth login (`POST /auth/login`): `p50 = 768.61 ms`, `p95 = 1.26 s`, `p99 = 1.32 s`

---

## 4. Honest Limitations

1. **Hosted Free Tier Dependencies:** Production Railway omits paid managed Redis and Kafka clusters (`KAFKA_LISTENER_AUTO_STARTUP=false`, PostgreSQL fallback for discovery/readiness); full Redis/Kafka runs cleanly locally via `.\scripts\start-local.ps1`.
2. **Single-Instance STOMP Broker:** Replace Spring's in-memory simple broker with Redis Pub/Sub or an external STOMP relay before scaling `services/api` past 1 replica.
3. **Browser E2E in CI:** Playwright browser UI tests in CI remain post-MVP; verified via Vitest + live local/prod STOMP/REST scripts.
