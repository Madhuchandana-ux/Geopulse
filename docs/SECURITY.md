# GeoPulse — Security Architecture & Threat Model

> **Scope:** Authentication, Authorization, WebSocket Security, Data Protection, Rate Limiting, Secrets Management, and STRIDE Risk Mitigation

---

## 1. Security Principles

1. **Zero Plaintext Credentials:** Passwords are hashed using Spring Security's `Argon2PasswordEncoder` (recommended) or `BCryptPasswordEncoder` with strong work factors. Refresh tokens are stored exclusively as SHA-256 hashes.
2. **Least Privilege & Defense in Depth:** Every endpoint and WebSocket destination validates both **role** (RBAC) and **resource ownership** (ABAC) in the service layer.
3. **No Secrets in Source Control or Logs:** All secrets (`JWT_SECRET`, `DB_PASSWORD`, Sentry DSN, Kafka credentials) are injected via environment variables; `.env` is gitignored and structured logs redact `Authorization`, cookies, and password fields.
4. **Fail Closed:** Missing or invalid JWTs, expired tokens, unverified providers attempting to go online, or unauthorized STOMP subscriptions are denied explicitly.

---

## 2. Authentication Architecture

### 2.1 Token Design
- **Access Token (JWT):** Short-lived (configurable, e.g., 15 minutes), signed with HMAC-SHA256 (`HS256` with >= 256-bit secret) or asymmetric `RS256` (recommended if external verifiers are introduced later). Claims:
  - `sub`: `userId` (UUID)
  - `role`: `CUSTOMER` | `PROVIDER` | `ADMIN`
  - `iat`, `exp`, `jti`
  - *(Avoid placing sensitive PII such as phone numbers or addresses inside JWT claims.)*
- **Refresh Token (Opaque + DB-Tracked):** Cryptographically random 256-bit token whose SHA-256 hash is persisted in `refresh_tokens` along with `family_id`.
  - **Rotation on Every Refresh:** Using a refresh token issues a new access + refresh token pair and marks the old refresh token revoked (`replaced_by_token_id`).
  - **Reuse Detection:** If a previously rotated refresh token is presented again (indicating theft/replay), the entire `family_id` is immediately revoked, forcing re-authentication.

### 2.2 Token Transport Trade-Off (Web SPA)
- **Access Token:** Held in **in-memory JavaScript state** and sent in `Authorization: Bearer <token>` headers for REST and STOMP `CONNECT` frames. (Never stored in `localStorage` to minimize XSS token theft impact.)
- **Refresh Token:**
  - **Recommended:** `HttpOnly; Secure; SameSite=Lax` cookie scoped to `/api/v1/auth` (requires custom subdomains e.g. `app.<domain>` and `api.<domain>` sharing the same eTLD+1).
  - **Fallback if cross-site domains (`*.vercel.app` -> `*.up.railway.app`) are used during early staging:** `HttpOnly; Secure; SameSite=None` cookie with strict CORS origin allowlist and CSRF Origin/Referer header verification on `/auth/refresh` and `/auth/logout`.

### 2.3 Authentication Sequence

```mermaid
sequenceDiagram
    autonumber
    actor User
    participant Web as React SPA
    participant Auth as AuthController / AuthService
    participant PG as PostgreSQL

    User->>Web: Submit email + password
    Web->>Auth: POST /api/v1/auth/login
    Auth->>PG: Fetch user by normalized email
    Auth->>Auth: Verify password hash (constant-time) & check status == ACTIVE
    Auth->>PG: Store SHA-256(refreshToken) in refresh_tokens
    Auth-->>Web: 200 OK { accessToken, user } + Set-Cookie: refresh_token (HttpOnly)

    Note over Web,Auth: On Access Token Expiry
    Web->>Auth: POST /api/v1/auth/refresh (Cookie: refresh_token)
    Auth->>PG: Lookup SHA-256(refresh_token)
    alt Token valid & unrevoked
        Auth->>PG: Revoke old token, insert rotated token in same family_id
        Auth-->>Web: 200 OK { newAccessToken } + Set-Cookie: new_refresh_token
    else Token already revoked (Reuse Detected!)
        Auth->>PG: Revoke entire family_id
        Auth-->>Web: 401 Unauthorized (Force re-login)
    end
```

---

## 3. Authorization Model (RBAC + Resource Ownership)

1. **URL & Method Security:** Spring Security `SecurityFilterChain` + `@EnableMethodSecurity` (`@PreAuthorize`) enforces coarse role access:
   - `/api/v1/auth/login`, `/register`, `/refresh`, `/categories`, `/actuator/health`: Permit appropriately (health details restricted).
   - `/api/v1/admin/**`: Strictly `hasRole('ADMIN')`.
   - `/api/v1/providers/me/**`: Strictly `hasRole('PROVIDER')`.
   - `/api/v1/bookings` (`POST`): Strictly `hasRole('CUSTOMER')`.
2. **Object-Level Authorization (BOLA/IDOR Prevention):**
   - `GET /bookings/{id}` verifies `booking.customerId == currentUserId` OR `booking.provider.userId == currentUserId` OR `role == ADMIN`.
   - `POST /bookings/{id}/accept` and `/reject` verify the authenticated user is the **assigned provider** (`booking.provider.userId == currentUserId`).
   - `GET /providers/nearby` returns only `VERIFIED` + `ONLINE` providers; unverified or suspended providers are excluded at query level.

---

## 4. WebSocket & STOMP Security

WebSockets bypass standard per-request HTTP filters after the initial upgrade, so security is enforced at the STOMP channel layer via a Spring `ChannelInterceptor`:

1. **`CONNECT` Frame:** Extract `Authorization: Bearer <jwt>` from STOMP native headers, validate JWT signature/expiry and user `ACTIVE` status, and attach authenticated `Principal` to the STOMP session. Reject unauthenticated connections immediately.
2. **`SUBSCRIBE` Frame:**
   - `/topic/bookings.{bookingId}.tracking`: Query booking ownership (`customerId == userId` or `provider.userId == userId` or `ADMIN`) AND verify booking status is trackable (`ACCEPTED`, `PROVIDER_EN_ROUTE`, `IN_PROGRESS`). Deny all other subscriptions.
   - `/user/queue/**`: Automatically scoped by Spring's `UserDestinationMessageHandler` to the authenticated session `Principal`.
3. **`SEND` Frame:**
   - `/app/provider.location`: Verify `Principal` has `ROLE_PROVIDER`, is `VERIFIED`, and passes Redis rate limiting; ignore any `providerId` field in payload and derive identity strictly from the authenticated `Principal`.
4. **Session Expiry & Revocation:** Because a long-lived WS session outlives a 15-minute JWT, clients periodically refresh or reconnect, and booking completion/cancellation triggers server-side termination or message cessation on that booking's tracking channel.

---

## 5. Input Validation, Transport & Web App Hardening

- **CORS Policy:** Explicit allowlist of frontend origins (`CORS_ALLOWED_ORIGINS` env var; never `*` with `allowCredentials=true`).
- **CSRF Protection:** Stateless REST endpoints using `Authorization: Bearer` tokens disable session-based CSRF; `/auth/refresh` and `/auth/logout` (if cookie-backed) validate `Origin`/`Referer` headers against the CORS allowlist alongside `SameSite` cookies.
- **Validation:** Jakarta Bean Validation (`@NotBlank`, `@Email`, `@DecimalMin("-90.0")`, `@DecimalMax("90.0")`, etc.) on all DTOs; strict enum parsing; max pagination `size` clamped server-side.
- **SQL Injection Prevention:** Parameterized Spring Data JPA / JPQL / native queries only; zero string-concatenated SQL.
- **Security Headers:** `Strict-Transport-Security`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: strict-origin-when-cross-origin`, and strict CSP headers configured on Vercel/backend responses.

---

## 6. Rate Limiting & Abuse Controls

Implemented via Redis sliding-window / token-bucket counters (with safe fallback if Redis is degraded):

| Scope | Key | Purpose |
| :--- | :--- | :--- |
| `POST /auth/login`, `/register` | Client IP + Email | Brute-force & credential stuffing mitigation |
| `GET /providers/nearby` | `userId` / IP | Prevents scraping provider locations across grid cells |
| `POST /bookings` | `userId` | Prevents booking spam alongside `Idempotency-Key` |
| `PUT /providers/me/location` & WS `/app/provider.location` | `providerId` | Caps GPS ping frequency to protect Redis/WS fan-out |

---

## 7. Privacy & Location Data Protection

- **Minimize Location Exposure:** Customer nearby search returns coarse/current distance and optional map pin only for `ONLINE` providers who opted into discovery. Exact continuous route tracking is restricted strictly to the booking's customer while the job is active.
- **PII Hygiene in Telemetry & Events:** Kafka events carry entity UUIDs rather than emails, phone numbers, or addresses where avoidable. Sentry error scrubbing strips `Authorization`, `Cookie`, `password`, and `token` fields before transmission.
- **Auditability:** All admin actions (`SUSPEND_USER`, `VERIFY_PROVIDER`, `RETRY_OUTBOX`) write immutable records to `admin_audit_logs` with `actor_user_id` and `trace_id`.

---

## 8. STRIDE Threat Summary

| Threat Category | Example Attack Vector | Control / Mitigation |
| :--- | :--- | :--- |
| **Spoofing** | Forged JWT or provider impersonation on WS location frame | Strong JWT validation; WS `Principal` binding; ignore client-supplied `providerId` |
| **Tampering** | Modifying booking price or status out of sequence | Server computes `quoted_amount` from DB `provider_services`; strict state machine + `@Version` |
| **Repudiation** | Disputed booking cancellation or admin ban | Immutable `booking_status_history` and `admin_audit_logs` with actor & timestamp |
| **Information Disclosure** | Unauthorized customer subscribing to `/topic/bookings.{id}.tracking` | STOMP `SUBSCRIBE` interceptor checks booking ownership & active status |
| **Denial of Service** | Flood of GPS updates or nearby Geohash scrapes | Redis rate limits on location pings & search; pagination caps; HikariCP & WS buffer bounds |
| **Elevation of Privilege** | Registering with `role: ADMIN` or unverified provider going `ONLINE` | Self-registration rejects `ADMIN`; `ONLINE` transition enforces `verification_status == VERIFIED` |
