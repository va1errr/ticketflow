package com.ticketflow.reservation;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.ticketflow.common.PageResponse;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ReservationRepository {
    private final JdbcClient jdbc;

    public ReservationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<BigDecimal> holdTickets(long eventId, int quantity) {
        return jdbc.sql("""
                UPDATE events
                SET available_tickets = available_tickets - :quantity, version = version + 1
                WHERE id = :eventId AND status = 'OPEN' AND starts_at > clock_timestamp()
                  AND available_tickets >= :quantity
                RETURNING price
                """).param("eventId", eventId).param("quantity", quantity).query(BigDecimal.class).optional();
    }

    boolean eventExists(long eventId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM events WHERE id = :id)")
                .param("id", eventId).query(Boolean.class).single();
    }

    Reservation insert(long userId, long eventId, int quantity, BigDecimal price, long ttlMillis) {
        return jdbc.sql("""
                INSERT INTO reservations (id, user_id, event_id, quantity, total_price, status, expires_at)
                VALUES (:id, :userId, :eventId, :quantity, :price, 'PENDING',
                        clock_timestamp() + :ttlMillis * interval '1 millisecond')
                RETURNING *
                """).param("id", UUID.randomUUID()).param("userId", userId).param("eventId", eventId)
                .param("quantity", quantity).param("price", price).param("ttlMillis", ttlMillis)
                .query(ReservationRepository::map).single();
    }

    Optional<Reservation> findById(UUID id) {
        return jdbc.sql("SELECT * FROM reservations WHERE id = :id").param("id", id)
                .query(ReservationRepository::map).optional();
    }

    Optional<Reservation> findOwned(UUID id, long userId) {
        return jdbc.sql("SELECT * FROM reservations WHERE id = :id AND user_id = :userId")
                .param("id", id).param("userId", userId).query(ReservationRepository::map).optional();
    }

    Optional<Reservation> lockOwned(UUID id, long userId) {
        return jdbc.sql("SELECT * FROM reservations WHERE id = :id AND user_id = :userId FOR UPDATE")
                .param("id", id).param("userId", userId).query(ReservationRepository::map).optional();
    }

    Optional<UUID> lockNextExpired() {
        return jdbc.sql("""
                SELECT id FROM reservations
                WHERE status = 'PENDING' AND expires_at <= statement_timestamp()
                ORDER BY expires_at, id
                LIMIT 1 FOR UPDATE SKIP LOCKED
                """).query(UUID.class).optional();
    }

    Optional<Reservation> transition(UUID id, ReservationStatus status) {
        return jdbc.sql("""
                UPDATE reservations
                SET status = :status, updated_at = clock_timestamp()
                WHERE id = :id AND status = 'PENDING'
                  AND CASE WHEN :expiring THEN expires_at <= clock_timestamp()
                           ELSE expires_at > clock_timestamp() END
                RETURNING *
                """).param("id", id).param("status", status.name())
                .param("expiring", status == ReservationStatus.EXPIRED)
                .query(ReservationRepository::map).optional();
    }

    void returnTickets(Reservation reservation) {
        jdbc.sql("""
                UPDATE events
                SET available_tickets = available_tickets + :quantity, version = version + 1
                WHERE id = :id
                """).param("quantity", reservation.quantity()).param("id", reservation.eventId()).update();
    }

    PageResponse<Reservation> listOwned(long userId, int page, int size) {
        List<Reservation> items = jdbc.sql("""
                SELECT * FROM reservations WHERE user_id = :id
                ORDER BY created_at DESC, id DESC LIMIT :size OFFSET :offset
                """).param("id", userId).param("size", size).param("offset", (long) page * size)
                .query(ReservationRepository::map).list();

        long total = jdbc.sql("SELECT count(*) FROM reservations WHERE user_id = :id")
                .param("id", userId).query(Long.class).single();
        return new PageResponse<>(items, page, size, total);
    }

    public PageResponse<Reservation> listForEvent(long eventId, int page, int size) {
        List<Reservation> items = jdbc.sql("""
                SELECT * FROM reservations WHERE event_id = :id
                ORDER BY created_at DESC, id DESC LIMIT :size OFFSET :offset
                """).param("id", eventId).param("size", size).param("offset", (long) page * size)
                .query(ReservationRepository::map).list();

        long total = jdbc.sql("SELECT count(*) FROM reservations WHERE event_id = :id")
                .param("id", eventId).query(Long.class).single();
        return new PageResponse<>(items, page, size, total);
    }

    private static Reservation map(ResultSet row, int index) throws SQLException {
        return new Reservation(row.getObject("id", UUID.class), row.getLong("user_id"), row.getLong("event_id"),
                row.getInt("quantity"), row.getBigDecimal("total_price"),
                ReservationStatus.valueOf(row.getString("status")),
                row.getObject("expires_at", OffsetDateTime.class).toInstant(),
                row.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
