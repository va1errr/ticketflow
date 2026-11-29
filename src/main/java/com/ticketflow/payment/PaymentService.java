package com.ticketflow.payment;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentService {
    private final JdbcClient jdbc;

    public PaymentService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Payment simulate(UUID reservationId, BigDecimal amount) {
        return jdbc.sql("""
                INSERT INTO payments (id, reservation_id, amount, status)
                VALUES (:id, :reservationId, :amount, 'SUCCESS')
                RETURNING *
                """).param("id", UUID.randomUUID()).param("reservationId", reservationId).param("amount", amount)
                .query(PaymentService::map).single();
    }

    public Payment get(UUID reservationId) {
        return jdbc.sql("SELECT * FROM payments WHERE reservation_id = :id").param("id", reservationId)
                .query(PaymentService::map).single();
    }

    private static Payment map(ResultSet row, int index) throws SQLException {
        return new Payment(row.getObject("id", UUID.class), row.getObject("reservation_id", UUID.class),
                row.getBigDecimal("amount"), row.getString("status"),
                row.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
