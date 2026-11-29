package com.ticketflow.reservation;

import jakarta.validation.constraints.Positive;

public record ReservationRequest(@Positive long eventId, @Positive int quantity) {
}
