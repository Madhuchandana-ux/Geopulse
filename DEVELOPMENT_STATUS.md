# GeoPulse — Development Status

**Last Updated:** 2026-12-07  
**Current Phase:** Production-Ready MVP Baseline (Local Infra, Backend, Frontend, Live E2E + STOMP WebSocket, Docker Image, CI/CD, and Deployment Configs Verified)

---

## 1. Environment & Toolchain Inventory

| Tool | Status | Details |
| :--- | :--- | :--- |
| **Java 21 (Temurin)** | Available | Installed at `C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot` (`21.0.13.1`). |
| **Maven (Wrapper)** | Available in `services/api` | `services/api/mvnw.cmd` (`Apache Maven 3.10.2`), builds executable JAR (`api-0.1.0-SNAPSHOT.jar`). |
| **Node.js & npm** | Available | Node `v26.14.0`, npm `11.21.3`. |
| **Docker & Compose CLI** | Running & Healthy | `geopulse-postgres` (healthy), `geopulse-redis` (healthy), `geopulse-kafka` (healthy), `geopulse-kafka-init` (exited `0`). Local backend image `geopulse-api:local` built cleanly. |
| **Playwright / k6 / JMeter / Newman** | Not installed locally | Live E2E + STOMP WebSocket suite executed via Node (`@stomp/stompjs` + `fetch`); small HTTP concurrency sanity benchmark run via Node (`perf_sanity.mjs`). |

---

## 2. Phase Progress

- [x] **Phase A — Baseline & Infrastructure:** PostgreSQL 16, Redis 7, and Kafka 3.9 KRaft healthy (`CONTROLLER://:9093` fix in `infra/docker/docker-compose.yml` without deleting volumes; all 5 topics created).
- [x] **Phase B — Live E2E & STOMP WebSocket Verification:** Verified full Customer, Provider, and Admin flows plus real `@stomp/stompjs` WebSocket `CONNECT`, `SUBSCRIBE`, `SEND /app/provider.location`, unauthorized subscriber rejection, spoofing rejection, completed-booking cutoff, and reconnection against live PostgreSQL, Redis, and Kafka.
- [x] **Phase C — Production Deployment Readiness:** Created multi-stage non-root `services/api/Dockerfile`, `services/api/.dockerignore`, `services/api/src/main/resources/application-prod.yml`, graceful shutdown in `application.yml`, `railway.toml`, `apps/web/vercel.json`, `apps/web/.env.production.example`, and updated `.env.example`. Verified `docker build -t geopulse-api:local services/api`.
- [x] **Phase D — CI/CD:** Created `.github/workflows/ci.yml` (Maven tests + package, frontend typecheck + Vitest + build + `npm audit --omit=dev --audit-level=high`, Docker image build, committed `.env`/private-key hygiene checks).
- [x] **Phase E — Security & Performance Checks:** Audited JWT/refresh rotation, RBAC/ownership, CSRF/CORS, STOMP authorization, parameterized queries, rate limiting, and log hygiene; ran `npm audit` (0 runtime vulnerabilities; 3 dev-only `vitest`/`tinypool` advisories) and a 50-request local concurrency sanity check.
- [x] **Phase F — Documentation & Final Verification:** Upgraded `README.md` and `DEVELOPMENT_STATUS.md`; re-ran full backend and frontend suites after final edits.

---

## 3. Verification Summary

- **Backend Unit & WebMvc Suite (`services/api`):** `mvnw.cmd test` — **75 tests run, 0 failures, 0 errors, 0 skipped** across 19 test classes.
- **Frontend (`apps/web`):** `npm run typecheck` passed, `npm test` passed (**5 test files, 12 tests passed**), `npm run build` passed (`dist/`).
- **Docker Build:** `docker build -t geopulse-api:local services/api` succeeded cleanly (multi-stage Temurin 21 JDK -> JRE Alpine with non-root `geopulse` user).
- **Live E2E & WebSocket STOMP Suite (`verify_live_e2e_ws.mjs`):** All Customer, Provider, Admin (including synthetic `FAILED` outbox inspect & retry), Kafka notification, and live STOMP WebSocket authorization/tracking/reconnect/completion checks passed against live PostgreSQL, Redis, and Kafka.
- **Local Performance Sanity Check (`perf_sanity.mjs`):** `GET /api/v1/providers/nearby` (50 requests, concurrency 10, concurrent with local Docker build): 50/50 HTTP 200, 20.6 req/s, p50 `351.35 ms`, p95 `1102.65 ms` (small local machine sanity check only; not a production capacity test).

---

## 4. Remaining Manual Actions for Production Deployment

1. **Git Approval:** Review and commit/push changes (`git add` / `git commit` / `git push`) when ready.
2. **Railway & Managed Services:** Provision Railway project (`railway.toml`), PostgreSQL, Redis, and managed Kafka (Confluent Cloud / Redpanda / Upstash Kafka), and set production secrets (`JWT_SECRET`, `DB_*`, `REDIS_*`, `KAFKA_*`, `CORS_ALLOWED_ORIGINS`, `BOOTSTRAP_ADMIN_*`).
3. **Vercel Frontend:** Connect `apps/web` to Vercel and set `VITE_API_BASE_URL` and `VITE_WS_URL` (matching custom root domain subdomains if using `SameSite=Lax` refresh cookies, or `AUTH_COOKIE_SAME_SITE=None` with `AUTH_COOKIE_SECURE=true`).
4. **Post-MVP Enhancements:** Add Testcontainers integration tests, Playwright browser E2E, k6/JMeter load baselines, and Redis Pub/Sub STOMP fan-out before scaling `services/api` beyond 1 replica.
