\set ON_ERROR_STOP on

SELECT e.id, e.capacity, e.available_tickets, coalesce(sum(r.quantity), 0) AS occupied
FROM events e
LEFT JOIN reservations r ON r.event_id = e.id AND r.status IN ('PENDING', 'CONFIRMED')
GROUP BY e.id
HAVING e.capacity <> e.available_tickets + coalesce(sum(r.quantity), 0);
