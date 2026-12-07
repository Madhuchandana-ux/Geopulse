# GeoPulse — REST API & WebSocket Specification

> **Base Path:** `/api/v1`  
> **WebSocket Endpoint:** `/ws` (STOMP over WebSocket / SockJS fallback optional)  
> **Error Format:** RFC 7807 `application/problem+json`

---

## 1. Global API Conventions

### 1.1 Standard Headers
- `Authorization: Bearer <access_token>` — Required on all protected REST endpoints.
- `Content-Type: application/json` — Standard request/response media type.
- `Idempotency-Key: <uuid-v4>` — Required on `POST /api/v1/bookings` (and recommended on sensitive state transitions).
- `X-Request-Id` / `traceparent` — Optional client correlation/W3C trace headers propagated through logs, Outbox, and Kafka.

### 1.2 Standard Pagination Envelope
List endpoints return paginated results (`page` 0-indexed, `size` capped at `100`):

```json
{
  "items": [],
  "page": 0,
  "size": 20,
  "totalElements": 42,
  "totalPages": 3
}
```

### 1.3 Standard Error Response (RFC 7807 `ProblemDetail`)
```json
{
  "type": "https://geopulse.dev/errors/booking-state-conflict",
  "title": "Booking State Conflict",
  "status": 409,
  "detail": "Booking cannot transition from CANCELLED to ACCEPTED.",
  "instance": "/api/v1/bookings/b8c1d2e3-f4a5-6789-0123-456789abcdef/accept",
  "errorCode": "BOOKING_STATE_CONFLICT",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "timestamp": "2026-12-07T05:35:00Z",
  "violations": []
}
```
- Validation errors (`400 Bad Request`) populate `violations: [{ "field": "latitude", "message": "must be <= 90" }]`.

---

## 2. Authentication & Identity Endpoints

| Method | Endpoint | Auth | Description |
| :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/auth/register` | Public | Register a new `CUSTOMER` or `PROVIDER` account |
| `POST` | `/api/v1/auth/login` | Public | Authenticate with email + password; returns access token & issues refresh token |
| `POST` | `/api/v1/auth/refresh` | Public (Refresh Token) | Rotate refresh token and obtain fresh JWT access token |
| `POST` | `/api/v1/auth/logout` | Authenticated | Revoke current refresh token family |
| `GET` | `/api/v1/auth/me` | Authenticated | Return current user profile summary & role |

### `POST /api/v1/auth/register`
- **Note:** `role` may only be `CUSTOMER` or `PROVIDER` during self-registration; `ADMIN` accounts are provisioned out-of-band or by existing Admins.
- **Request:**
  ```json
  {
    "email": "asha@example.com",
    "password": "StrongPassword!123",
    "fullName": "Asha Verma",
    "phoneNumber": "+919876543210",
    "role": "CUSTOMER"
  }
  ```
- **Responses:** `201 Created` (User summary + tokens), `400 Bad Request` (validation), `409 Conflict` (`EMAIL_ALREADY_EXISTS`).

### `POST /api/v1/auth/login`
- **Request:** `{ "email": "asha@example.com", "password": "..." }`
- **Responses:** `200 OK` (`accessToken`, `expiresInSeconds`, `user`; refresh token in `HttpOnly` cookie or body per finalized transport decision), `401 Unauthorized`, `403 Forbidden` (account suspended).

---

## 3. Service Categories & Customer Discovery

| Method | Endpoint | Auth | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/categories` | Public / Authenticated | List active service categories (Redis-cached) |
| `GET` | `/api/v1/providers/nearby` | Authenticated (`CUSTOMER`, `ADMIN`) | Discover nearby `ONLINE` & `VERIFIED` providers via 9-cell Geohash + Haversine |
| `GET` | `/api/v1/providers/{providerId}` | Authenticated | View public provider profile & offered services |

### `GET /api/v1/providers/nearby`
- **Query Params:**
  - `lat` (required, `-90..90`)
  - `lng` (required, `-180..180`)
  - `radiusKm` (optional, default `5.0`, max `25.0`)
  - `categoryId` (required, UUID)
  - `limit` (optional, default `20`, max `50`)
- **Response (`200 OK`):**
  ```json
  {
    "searchCenter": { "lat": 12.9716, "lng": 77.5946, "geohash": "tdr1y9" },
    "radiusKm": 5.0,
    "providers": [
      {
        "providerId": "p9999999-8888-7777-6666-555555555555",
        "displayName": "QuickFix Electricals",
        "ratingAvg": 4.85,
        "ratingCount": 42,
        "distanceKm": 1.42,
        "availabilityStatus": "ONLINE",
        "service": {
          "categoryId": "cat-elec-01",
          "categoryName": "Electrical",
          "baseRate": 350.00,
          "currency": "INR"
        },
        "lastLocationUpdatedAt": "2026-12-07T05:32:10Z"
      }
    ]
  }
  ```

---

## 4. Provider Profile, Availability & Location Endpoints

| Method | Endpoint | Auth | Description |
| :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/providers/profile` | `PROVIDER` | Create provider profile & offered services (initially `PENDING` verification) |
| `GET` | `/api/v1/providers/me/profile` | `PROVIDER` | Retrieve own provider profile & verification state |
| `PUT` | `/api/v1/providers/me/profile` | `PROVIDER` | Update display name, bio, service radius, offered categories/rates |
| `PATCH` | `/api/v1/providers/me/availability` | `PROVIDER` | Toggle availability (`ONLINE` / `OFFLINE`) |
| `PUT` | `/api/v1/providers/me/location` | `PROVIDER` | REST fallback for updating live coordinates (primary is WS `/app/provider.location`) |

### `PATCH /api/v1/providers/me/availability`
- **Precondition:** Only `VERIFIED` providers can switch to `ONLINE`.
- **Request:** `{ "availabilityStatus": "ONLINE", "latitude": 12.9716, "longitude": 77.5946 }`
- **Response:** `200 OK` with updated status; `403 Forbidden` (`PROVIDER_NOT_VERIFIED`).

---

## 5. Booking & Dispatch Endpoints

| Method | Endpoint | Auth | Description |
| :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/bookings` | `CUSTOMER` | Create a new booking (requires `Idempotency-Key` header) |
| `GET` | `/api/v1/bookings` | `CUSTOMER`, `PROVIDER` | Paginated booking history scoped to authenticated user's role (`?status=...&page=0&size=20`) |
| `GET` | `/api/v1/bookings/{bookingId}` | Owner `CUSTOMER`, Assigned `PROVIDER`, `ADMIN` | Detailed booking view |
| `GET` | `/api/v1/bookings/{bookingId}/history` | Owner `CUSTOMER`, Assigned `PROVIDER`, `ADMIN` | Immutable status transition timeline |
| `POST` | `/api/v1/bookings/{bookingId}/accept` | Assigned `PROVIDER` | Transition `REQUESTED` -> `ACCEPTED` |
| `POST` | `/api/v1/bookings/{bookingId}/reject` | Assigned `PROVIDER` | Transition `REQUESTED` -> `REJECTED` (optional reason) |
| `POST` | `/api/v1/bookings/{bookingId}/cancel` | Owner `CUSTOMER` / Assigned `PROVIDER` / `ADMIN` | Transition allowed pre-start states -> `CANCELLED` |
| `PATCH` | `/api/v1/bookings/{bookingId}/status` | Assigned `PROVIDER` | Advance active job (`PROVIDER_EN_ROUTE`, `IN_PROGRESS`, `COMPLETED`) |

### `POST /api/v1/bookings`
- **Required Header:** `Idempotency-Key: <uuid>`
- **Request:**
  ```json
  {
    "providerId": "p9999999-8888-7777-6666-555555555555",
    "categoryId": "cat-elec-01",
    "serviceAddress": "12 MG Road, Bengaluru",
    "serviceLatitude": 12.9716,
    "serviceLongitude": 77.5946,
    "customerNotes": "Main breaker tripping intermittently",
    "scheduledAt": null
  }
  ```
- **Responses:** `201 Created`, `400 Bad Request`, `409 Conflict` (`PROVIDER_UNAVAILABLE` or idempotency mismatch), `422 Unprocessable Entity`.

### `PATCH /api/v1/bookings/{bookingId}/status`
- **Request:** `{ "status": "PROVIDER_EN_ROUTE" }` (or `IN_PROGRESS`, `COMPLETED`)
- **Responses:** `200 OK`, `403 Forbidden`, `409 Conflict` (`BOOKING_STATE_CONFLICT` / optimistic lock failure).

---

## 6. Notifications Endpoints

| Method | Endpoint | Auth | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/notifications` | Authenticated | Paginated notifications (`?unreadOnly=true`) |
| `PATCH` | `/api/v1/notifications/{notificationId}/read` | Owning User | Mark single notification as read |
| `POST` | `/api/v1/notifications/read-all` | Authenticated | Mark all user notifications as read |

---

## 7. Admin Operations Endpoints (`ROLE_ADMIN` Only)

| Method | Endpoint | Description |
| :--- | :--- | :--- |
| `GET` | `/api/v1/admin/users` | Search/filter users by role, status, email |
| `PATCH` | `/api/v1/admin/users/{userId}/status` | Suspend, activate, or deactivate user (writes `admin_audit_logs`) |
| `GET` | `/api/v1/admin/providers` | List providers filterable by `verificationStatus`, `availabilityStatus` |
| `PATCH` | `/api/v1/admin/providers/{providerId}/verification` | Approve (`VERIFIED`) or reject (`REJECTED`) provider onboarding |
| `POST` | `/api/v1/admin/categories` | Create service category (invalidates category Redis cache) |
| `PATCH` | `/api/v1/admin/categories/{categoryId}` | Update or deactivate service category |
| `GET` | `/api/v1/admin/bookings` | Monitor all bookings across statuses, dates, and providers |
| `GET` | `/api/v1/admin/analytics/overview` | Operational KPIs (booking counts by status, completion/cancellation rates, active online providers) |
| `GET` | `/api/v1/admin/audit-logs` | View immutable admin audit log |
| `GET` | `/api/v1/admin/outbox/failed` | Inspect failed Kafka outbox events for error investigation |
| `POST` | `/api/v1/admin/outbox/{eventId}/retry` | Requeue a `FAILED` outbox event back to `PENDING` |

---

## 8. WebSocket / STOMP Protocol Specification

### 8.1 Connection & Authentication
- **Endpoint:** `wss://<api-host>/ws`
- **STOMP `CONNECT` Frame Native Header:** `Authorization: Bearer <access_token>` (avoids placing JWTs in URL query strings where access logs could expose tokens).
- **Heartbeat:** Client and server negotiate STOMP heartbeats (e.g., `10000,10000` ms configurable).

### 8.2 Destinations & Payloads

| Direction | Destination | Authorized Role | Payload & Behavior |
| :--- | :--- | :--- | :--- |
| **Client -> Server** | `/app/provider.location` | `PROVIDER` | `{ "latitude": 12.9721, "longitude": 77.5951, "heading": 145.0, "speedKmh": 22.0, "clientTimestamp": "2026-12-07T05:31:12Z" }` |
| **Server -> Client** | `/topic/bookings.{bookingId}.tracking` | Owning `CUSTOMER`, Assigned `PROVIDER`, `ADMIN` (only while booking is `ACCEPTED`, `PROVIDER_EN_ROUTE`, or `IN_PROGRESS`) | `{ "bookingId": "...", "providerId": "...", "latitude": 12.9721, "longitude": 77.5951, "heading": 145.0, "speedKmh": 22.0, "recordedAt": "..." }` |
| **Server -> Client** | `/user/queue/notifications` | Authenticated User (user-scoped) | `{ "notificationId": "...", "bookingId": "...", "type": "BOOKING_ACCEPTED", "title": "...", "body": "...", "createdAt": "..." }` |
| **Server -> Client** | `/user/queue/bookings` | Authenticated Customer or Provider | Real-time booking status change payload to refresh active UI state without polling |

### 8.3 Reconnection & Resync Rule
WebSocket delivery is best-effort for live UX. On client reconnect, the frontend immediately calls `GET /api/v1/bookings/{id}` and `GET /api/v1/notifications?unreadOnly=true` to reconcile any updates missed while offline.
