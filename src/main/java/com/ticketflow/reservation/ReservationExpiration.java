package com.ticketflow.reservation;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "ticketflow.reservation.expiration-enabled", havingValue = "true")
public class ReservationExpiration {
    private static final int BATCH_SIZE = 100;

    private final ReservationService reservations;

    public ReservationExpiration(ReservationService reservations) {
        this.reservations = reservations;
    }

    @Scheduled(fixedDelayString = "${ticketflow.reservation.expiration-delay}")
    public void expire() {
        for (int processed = 0; processed < BATCH_SIZE && reservations.expireNext(); processed++) {
        }
    }
}
