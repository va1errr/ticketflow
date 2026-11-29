package com.ticketflow.reservation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record Reservation(UUID id, long userId, long eventId, int quantity, BigDecimal totalPrice,
                          ReservationStatus status, Instant expiresAt, Instant createdAt) {
    Reservation asCreated() {
        return new Reservation(id, userId, eventId, quantity, totalPrice, ReservationStatus.PENDING, expiresAt, createdAt);
    }
}
