# GeoPulse — Development Status

**Last Updated:** 2026-12-07  
**Current Phase:** Full MVP Verified (Live Production Deployed + Local Redis, Kafka, k6 Benchmarks, Security Hardening, Docker Image & CI/CD Verified)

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

- [x] **Live Production Setup & Admin Bootstrap:** Verified `BootstrapAdminRunner`, configured admin bootstrap on Railway, verified live admin login, approved `"Live Test Electricals"`, removed `BOOTSTRAP_ADMIN_PASSWORD`, and passed all 12/12 live Customer -> Provider -> WSS STOMP E2E & authorization boundary checks.
- [x] **Local Redis Integration & Resilience:** Verified cache hit/miss/TTL & admin invalidation (`cache:categories:active`), hot-geo Geohash buckets (`geo:bucket:*` / `geo:provider:loc:*`) & `OFFLINE` eviction, login rate limiting (`429 RATE_LIMIT_EXCEEDED`), and graceful outage fallback/recovery. Added 4 unit/regression tests (`87/87` published in `7ef2652`).
- [x] **Local Kafka Outbox & Consumer Idempotency:** Verified `geopulse.admin.events` and `geopulse.booking.events` publishing and `geopulse-api-cg` consumption (`LAG = 0`), in-app notification delivery, duplicate replay deduplication via `processed_events`, bounded producer failure timeouts (`max.block.ms=5000`, `delivery.timeout.ms=5000`), non-null exception summary logging in `OutboxRelayScheduler`, `RETRY`/`FAILED` outage behavior, and `POST /api/v1/admin/outbox/{id}/retry` recovery (`91/91` published in `bdd750a`).
- [x] **CI/CD Verification & Badges:** Verified `.github/workflows/ci.yml` (`Backend Test & Package`, `Frontend Typecheck, Test & Build`, `Docker Image Build & Hygiene Checks`) passing on `master` alongside native Railway and Vercel auto-deployments; added GitHub Actions status badge to `README.md`.
- [x] **Local k6 Performance Benchmarks:** Created [`perf/k6/geopulse-mvp-load.js`](perf/k6/geopulse-mvp-load.js) with remote-target safety guard and executed a 30s local benchmark via `grafana/k6:latest` (`320` requests, `8.70 req/s`, `0.00%` errors, `455/455` checks passed).
- [x] **Security & Reliability Hardening:** Delegated forwarded IP parsing strictly to Spring's `ForwardedHeaderFilter` (`request.getRemoteAddr()`), added scheme/authority validation for CSRF `Referer`, restricted production actuator exposure (`health,info` by default in `application-prod.yml`), added explicit security response headers (`nosniff`, `DENY`, `strict-origin-when-cross-origin`), verified `npm audit --omit=dev` (0 vulnerabilities), and added regression tests (`92/92`).
- [x] **Docker & Deployment Verification:** Rebuilt non-root `geopulse-api:local`, verified `prod`-profile smoke container health (`200`), disabled `/actuator/prometheus` (`404` under `prod`), and security headers against local Compose services.

---

## 3. Verification Metrics

- **Backend Unit & WebMvc Suite (`services/api`):** `mvnw.cmd test` — **92 tests run, 0 failures, 0 errors, 0 skipped**.
- **Frontend (`apps/web`):** `npm run typecheck` passed, `npm test` passed (**5 test files, 12 tests passed**), `npm run build` passed, `npm audit --omit=dev` reported **0 vulnerabilities**.
- **k6 Local Benchmark (`perf/k6/geopulse-mvp-load.js`):**
  - Throughput: `8.70 req/s` (`320` requests, `0.00%` error rate, `455/455` checks passed)
  - Overall latency: `p50 = 80.72 ms`, `p95 = 778.98 ms` (includes `BCrypt-12` login), `p99 = 1.23 s`
  - Nearby discovery (`GET /providers/nearby`): `p50 = 78.62 ms`, `p95 = 173.98 ms`, `p99 = 222.79 ms`
  - Location updates (`PUT /providers/me/location`): `p50 = 93.62 ms`, `p95 = 194.64 ms`, `p99 = 249.13 ms`
  - Booking creation (`POST /bookings`): `p50 = 102.33 ms`, `p95 = 208.37 ms`, `p99 = 247.91 ms`
  - Auth login (`POST /auth/login`): `p50 = 768.61 ms`, `p95 = 1.26 s`, `p99 = 1.32 s`

---

## 4. Honest Limitations & Next Post-MVP Steps

1. **Hosted Free Tier Dependencies:** Production Railway omits paid managed Redis and Kafka clusters (`KAFKA_LISTENER_AUTO_STARTUP=false`, PostgreSQL fallback for discovery/readiness), while full Redis/Kafka stacks are verified locally via Docker Compose.
2. **STOMP Scaling:** Replace Spring's in-memory STOMP simple broker with a Redis Pub/Sub / external STOMP relay before scaling `services/api` beyond a single instance.
3. **Browser E2E & Integration CI:** Add headless Playwright and Testcontainers CI stages when longer CI budgets are desired.
