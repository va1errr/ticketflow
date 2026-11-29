import http from 'k6/http';
import { check, fail } from 'k6';
import { Counter, Trend } from 'k6/metrics';
import exec from 'k6/execution';

const base = (__ENV.BASE_URL || 'http://localhost:8080') + '/api/v1';
const requests = Number(__ENV.REQUESTS || 1000);
const capacity = Number(__ENV.CAPACITY || 100);
const duration = new Trend('booking_duration', true);
const created = new Counter('bookings_created');
const rejected = new Counter('bookings_rejected');
const failures = new Counter('booking_failures');
const invariant = new Counter('invariant_failures');

export const options = {
  scenarios: {
    booking: {
      executor: 'shared-iterations',
      vus: Math.min(requests, Number(__ENV.VUS || 50)),
      iterations: requests,
      maxDuration: '5m',
    },
  },
  thresholds: {
    booking_failures: ['count==0'],
    bookings_created: [`count==${Math.min(requests, capacity)}`],
    bookings_rejected: [`count==${Math.max(0, requests - capacity)}`],
    invariant_failures: ['count==0'],
  },
  summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'p(99)'],
};

function post(path, json, token, key, expected = 200) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }
  if (key) {
    headers['Idempotency-Key'] = key;
  }
  return http.post(base + path, JSON.stringify(json), {
    headers,
    responseCallback: typeof expected === 'number' ? http.expectedStatuses(expected) : expected,
  });
}

function requireStatus(response, status) {
  if (response.status !== status) {
    fail(`HTTP ${response.status} от ${response.url}`);
  }
  return response;
}

export function setup() {
  if (!__ENV.ADMIN_EMAIL || !__ENV.ADMIN_PASSWORD) {
    fail('Задайте ADMIN_EMAIL и ADMIN_PASSWORD');
  }
  const admin = requireStatus(post('/auth/login', {
    email: __ENV.ADMIN_EMAIL,
    password: __ENV.ADMIN_PASSWORD,
  }), 200).json('accessToken');
  const run = `${Date.now()}-${Math.random().toString(36).slice(2)}`;
  const user = requireStatus(post('/auth/register', {
    email: `load-${run}@ticketflow.test`,
    password: `local-bench-${run}`,
  }, null, null, 201), 201).json('accessToken');
  const event = requireStatus(post('/admin/events', {
    title: `k6 ${run}`,
    description: 'Нагрузочный тест',
    location: 'Тестовое мероприятие',
    startsAt: new Date(Date.now() + 86400000).toISOString(),
    capacity,
    price: 10,
  }, admin, null, 201), 201).json('id');
  requireStatus(post(`/admin/events/${event}/open`, {}, admin), 200);

  return { admin, user, event, run };
}

export default function (data) {
  const response = post('/reservations', {
    eventId: data.event,
    quantity: 1,
  }, data.user, `${data.run}-${exec.scenario.iterationInTest}`, http.expectedStatuses(201, 409));
  const accepted = response.status === 201;
  const declined = response.status === 409 && response.json('code') === 'TICKETS_UNAVAILABLE';
  duration.add(response.timings.duration);
  created.add(Number(accepted));
  rejected.add(Number(declined));
  failures.add(Number(!accepted && !declined));
  check(response, { '201 или бизнес-отказ': () => accepted || declined });
}

export function teardown(data) {
  const response = requireStatus(http.get(`${base}/admin/events/${data.event}/statistics`, {
    headers: { Authorization: `Bearer ${data.admin}` },
  }), 200);
  const stats = response.json();
  const expected = Math.min(requests, capacity);
  const consistent = stats.reservedTickets === expected && stats.soldTickets === 0 &&
    stats.availableTickets + stats.reservedTickets === stats.capacity;
  invariant.add(Number(!consistent));
  check(stats, { 'вместимость соблюдена': () => consistent });
}
