\set ON_ERROR_STOP on
\timing on

CREATE TEMP TABLE bench_reservations (LIKE reservations);
INSERT INTO bench_reservations (id, user_id, event_id, quantity, total_price, status, expires_at, created_at, updated_at)
SELECT gen_random_uuid(), i % 1000 + 1, 1, 1, 100, 'CONFIRMED',
       now(), now() - i * interval '1 second', now()
FROM generate_series(1, 100000) AS i;

ANALYZE bench_reservations;
EXPLAIN (ANALYZE, BUFFERS)
SELECT * FROM bench_reservations WHERE user_id = 10 ORDER BY created_at DESC, id DESC LIMIT 20;

CREATE INDEX bench_reservations_user_created_idx ON bench_reservations (user_id, created_at DESC, id DESC);
ANALYZE bench_reservations;
EXPLAIN (ANALYZE, BUFFERS)
SELECT * FROM bench_reservations WHERE user_id = 10 ORDER BY created_at DESC, id DESC LIMIT 20;
