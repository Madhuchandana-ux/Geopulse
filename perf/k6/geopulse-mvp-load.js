import http from 'k6/http';
import { check, fail } from 'k6';
import { Trend } from 'k6/metrics';

const BASE_URL = (__ENV.K6_BASE_URL || 'http://127.0.0.1:8080').replace(/\/$/, '');
const ALLOW_REMOTE = __ENV.ALLOW_REMOTE_K6 === 'true';

if (!ALLOW_REMOTE && !/^https?:\/\/(127\.0\.0\.1|localhost|host\.docker\.internal)(:\d+)?$/i.test(BASE_URL)) {
  throw new Error(
    `Refusing to run k6 load test against non-local target ${BASE_URL}. ` +
      'Run against local infrastructure only (or explicitly set ALLOW_REMOTE_K6=true).'
  );
}

const API = `${BASE_URL}/api/v1`;

const authDuration = new Trend('geopulse_auth_duration', true);
const discoveryDuration = new Trend('geopulse_discovery_duration', true);
const bookingDuration = new Trend('geopulse_booking_duration', true);
const locationDuration = new Trend('geopulse_location_duration', true);

export const options = {
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
  scenarios: {
    auth_login_and_me: {
      executor: 'constant-arrival-rate',
      exec: 'authScenario',
      rate: 1,
      timeUnit: '1s',
      duration: '30s',
      preAllocatedVUs: 2,
      maxVUs: 4,
    },
    nearby_discovery: {
      executor: 'constant-arrival-rate',
      exec: 'discoveryScenario',
      rate: 4,
      timeUnit: '1s',
      duration: '30s',
      preAllocatedVUs: 4,
      maxVUs: 8,
    },
    bookings_create_and_list: {
      executor: 'constant-arrival-rate',
      exec: 'bookingScenario',
      rate: 1,
      timeUnit: '1s',
      duration: '30s',
      preAllocatedVUs: 2,
      maxVUs: 4,
    },
    provider_location_updates: {
      executor: 'constant-arrival-rate',
      exec: 'locationScenario',
      rate: 2,
      timeUnit: '1s',
      duration: '30s',
      preAllocatedVUs: 2,
      maxVUs: 4,
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    checks: ['rate>0.99'],
    'http_req_duration{endpoint:providers_nearby}': ['p(95)<250', 'p(99)<500'],
    'http_req_duration{endpoint:bookings_create}': ['p(95)<400', 'p(99)<800'],
    'http_req_duration{endpoint:provider_location}': ['p(95)<300', 'p(99)<600'],
    'http_req_duration{endpoint:auth_login}': ['p(95)<1500'],
  },
};

function jsonHeaders(token, extra = {}) {
  const headers = { 'Content-Type': 'application/json', ...extra };
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }
  return headers;
}

export function setup() {
  const health = http.get(`${BASE_URL}/actuator/health`);
  if (health.status !== 200) {
    fail(`API health check failed: status=${health.status} body=${health.body}`);
  }

  const catsRes = http.get(`${API}/categories`);
  if (catsRes.status !== 200) {
    fail(`Categories fetch failed: ${catsRes.status}`);
  }
  const categories = catsRes.json();
  if (!Array.isArray(categories) || categories.length === 0) {
    fail('No service categories found for k6 setup');
  }
  const categoryId = categories[0].id;

  const adminEmail = __ENV.K6_ADMIN_EMAIL || 'admin@geopulse.local';
  const adminPassword = __ENV.K6_ADMIN_PASSWORD || 'AdminStrongPass!123';
  const adminLogin = http.post(
    `${API}/auth/login`,
    JSON.stringify({ email: adminEmail, password: adminPassword }),
    { headers: jsonHeaders() }
  );
  if (adminLogin.status !== 200) {
    fail(`Admin login failed (${adminLogin.status}): check K6_ADMIN_EMAIL/K6_ADMIN_PASSWORD`);
  }
  const adminToken = adminLogin.json('accessToken');

  const ts = Date.now();
  const password = `K6LoadPass!${ts}`;
  const customers = [];
  for (let i = 0; i < 5; i += 1) {
    const email = `k6.cust.${ts}.${i}@example.com`;
    const reg = http.post(
      `${API}/auth/register`,
      JSON.stringify({
        email,
        password,
        fullName: `K6 Customer ${i}`,
        phoneNumber: `+141555510${i}`,
        role: 'CUSTOMER',
      }),
      { headers: jsonHeaders() }
    );
    if (reg.status !== 201) {
      fail(`Customer register failed (${reg.status}): ${reg.body}`);
    }
    customers.push({
      id: reg.json('user.id'),
      email,
      password,
      token: reg.json('accessToken'),
    });
  }

  const providers = [];
  for (let i = 0; i < 2; i += 1) {
    const email = `k6.prov.${ts}.${i}@example.com`;
    const reg = http.post(
      `${API}/auth/register`,
      JSON.stringify({
        email,
        password,
        fullName: `K6 Provider ${i}`,
        phoneNumber: `+141555520${i}`,
        role: 'PROVIDER',
      }),
      { headers: jsonHeaders() }
    );
    if (reg.status !== 201) {
      fail(`Provider register failed (${reg.status}): ${reg.body}`);
    }
    const provToken = reg.json('accessToken');
    const provUserId = reg.json('user.id');

    const prof = http.post(
      `${API}/providers/profile`,
      JSON.stringify({
        displayName: `K6 Provider ${ts}-${i}`,
        bio: 'Local k6 benchmark provider',
        serviceRadiusKm: 20,
        services: [{ categoryId, baseRate: 65, currency: 'USD' }],
      }),
      { headers: jsonHeaders(provToken) }
    );
    if (prof.status !== 201 && prof.status !== 200) {
      fail(`Provider profile failed (${prof.status}): ${prof.body}`);
    }
    const providerId = prof.json('id');

    const ver = http.patch(
      `${API}/admin/providers/${providerId}/verification`,
      JSON.stringify({ status: 'VERIFIED', reason: 'k6 setup verification' }),
      { headers: jsonHeaders(adminToken) }
    );
    if (ver.status !== 200) {
      fail(`Provider verify failed (${ver.status}): ${ver.body}`);
    }

    const lat = 12.9716 + i * 0.002;
    const lon = 77.5946 + i * 0.002;
    const avail = http.patch(
      `${API}/providers/me/availability`,
      JSON.stringify({ availabilityStatus: 'ONLINE', latitude: lat, longitude: lon }),
      { headers: jsonHeaders(provToken) }
    );
    if (avail.status !== 200) {
      fail(`Provider online failed (${avail.status}): ${avail.body}`);
    }

    providers.push({
      id: providerId,
      userId: provUserId,
      email,
      token: provToken,
      lat,
      lon,
    });
  }

  return { categoryId, customers, providers };
}

export function authScenario(data) {
  const idx = (__VU + __ITER) % data.customers.length;
  const customer = data.customers[idx];

  const loginRes = http.post(
    `${API}/auth/login`,
    JSON.stringify({ email: customer.email, password: customer.password }),
    { headers: jsonHeaders(), tags: { endpoint: 'auth_login' } }
  );
  authDuration.add(loginRes.timings.duration);
  const okLogin = check(loginRes, {
    'login status 200': (r) => r.status === 200,
    'login returns accessToken': (r) => Boolean(r.json('accessToken')),
  });
  if (!okLogin) return;

  const meRes = http.get(`${API}/auth/me`, {
    headers: jsonHeaders(loginRes.json('accessToken')),
    tags: { endpoint: 'auth_me' },
  });
  authDuration.add(meRes.timings.duration);
  check(meRes, {
    'auth me status 200': (r) => r.status === 200,
  });
}

export function discoveryScenario(data) {
  const customer = data.customers[(__VU + __ITER) % data.customers.length];
  const res = http.get(
    `${API}/providers/nearby?lat=12.9716&lng=77.5946&radiusKm=15&categoryId=${data.categoryId}`,
    { headers: jsonHeaders(customer.token), tags: { endpoint: 'providers_nearby' } }
  );
  discoveryDuration.add(res.timings.duration);
  check(res, {
    'nearby discovery status 200': (r) => r.status === 200,
    'nearby returns providers array': (r) => Array.isArray(r.json('providers')),
  });
}

export function bookingScenario(data) {
  const customer = data.customers[(__VU + __ITER) % data.customers.length];
  const provider = data.providers[(__VU + __ITER) % data.providers.length];
  const idemKey = `k6-book-${__VU}-${__ITER}-${Date.now()}`;
  const scheduledAt = new Date(Date.now() + 3600000 + (__VU * 10000 + __ITER) * 60000).toISOString();

  const createRes = http.post(
    `${API}/bookings`,
    JSON.stringify({
      providerId: provider.id,
      categoryId: data.categoryId,
      serviceAddress: `100 Benchmark Ave #${__ITER}`,
      serviceLatitude: 12.972,
      serviceLongitude: 77.595,
      customerNotes: 'k6 load scenario booking',
      scheduledAt,
    }),
    {
      headers: jsonHeaders(customer.token, { 'Idempotency-Key': idemKey }),
      tags: { endpoint: 'bookings_create' },
    }
  );
  bookingDuration.add(createRes.timings.duration);
  check(createRes, {
    'booking create status 201': (r) => r.status === 201,
  });

  const listRes = http.get(`${API}/bookings?page=0&size=10`, {
    headers: jsonHeaders(customer.token),
    tags: { endpoint: 'bookings_list' },
  });
  bookingDuration.add(listRes.timings.duration);
  check(listRes, {
    'booking list status 200': (r) => r.status === 200,
  });
}

export function locationScenario(data) {
  const provider = data.providers[(__VU + __ITER) % data.providers.length];
  const jitter = ((__ITER % 10) - 5) * 0.0001;

  const res = http.put(
    `${API}/providers/me/location`,
    JSON.stringify({
      latitude: provider.lat + jitter,
      longitude: provider.lon - jitter,
      accuracy: 7.5,
    }),
    { headers: jsonHeaders(provider.token), tags: { endpoint: 'provider_location' } }
  );
  locationDuration.add(res.timings.duration);
  check(res, {
    'location update status 200': (r) => r.status === 200,
  });
}
