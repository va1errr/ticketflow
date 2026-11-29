package com.ticketflow.analytics;

import com.ticketflow.common.ApiException;
import com.ticketflow.common.PageResponse;
import com.ticketflow.reservation.Reservation;
import com.ticketflow.reservation.ReservationRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AnalyticsService {
    private final JdbcClient jdbc;
    private final ReservationRepository reservations;

    public AnalyticsService(JdbcClient jdbc, ReservationRepository reservations) {
        this.jdbc = jdbc;
        this.reservations = reservations;
    }

    public EventStatistics statistics(long eventId) {
        return jdbc.sql("""
                SELECT e.id, e.capacity, e.available_tickets,
                       coalesce(sum(r.quantity) FILTER (WHERE r.status = 'PENDING'), 0) AS reserved_tickets,
                       coalesce(sum(r.quantity) FILTER (WHERE r.status = 'CONFIRMED'), 0) AS sold_tickets,
                       count(r.id) AS reservations,
                       coalesce(sum(r.total_price) FILTER (WHERE r.status = 'CONFIRMED'), 0) AS revenue
                FROM events e LEFT JOIN reservations r ON r.event_id = e.id
                WHERE e.id = :id
                GROUP BY e.id
                """).param("id", eventId)
                .query((row, index) -> new EventStatistics(
                        row.getLong("id"), row.getInt("capacity"), row.getInt("available_tickets"),
                        row.getLong("reserved_tickets"), row.getLong("sold_tickets"),
                        row.getLong("reservations"), row.getBigDecimal("revenue")))
                .optional().orElseThrow(AnalyticsService::eventNotFound);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Reservation> reservations(long eventId, int page, int size) {
        boolean exists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM events WHERE id = :id)")
                .param("id", eventId).query(Boolean.class).single();
        if (!exists) {
            throw eventNotFound();
        }
        return reservations.listForEvent(eventId, page, size);
    }

    private static ApiException eventNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "EVENT_NOT_FOUND", "Мероприятие не найдено");
    }
}
