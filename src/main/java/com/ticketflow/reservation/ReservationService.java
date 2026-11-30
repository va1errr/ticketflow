package com.ticketflow.reservation;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;

import com.ticketflow.common.ApiException;
import com.ticketflow.common.PageResponse;
import com.ticketflow.payment.Payment;
import com.ticketflow.payment.PaymentService;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReservationService {
    private final ReservationRepository reservations;
    private final IdempotencyRepository idempotency;
    private final PaymentService payments;
    private final ReservationTransactions transactions;
    private final MeterRegistry metrics;
    private final long ttlMillis;

    public ReservationService(ReservationRepository reservations, IdempotencyRepository idempotency,
                              PaymentService payments, ReservationTransactions transactions, MeterRegistry metrics,
                              @Value("${ticketflow.reservation.ttl}") Duration ttl) {
        this.reservations = reservations;
        this.idempotency = idempotency;
        this.payments = payments;
        this.transactions = transactions;
        this.metrics = metrics;
        this.ttlMillis = ttl.toMillis();
        if (ttlMillis <= 0) {
            throw new IllegalArgumentException("Срок брони должен быть положительным");
        }
    }

    public Reservation create(long userId, String key, ReservationRequest request) {
        String hash = hash(request);
        Creation result = transactions.run(() -> createInTransaction(userId, key, hash, request));
        metrics.counter("ticketflow.reservations.requests", "outcome", result.outcome()).increment();
        if (result.error() != null) {
            throw result.error().exception();
        }
        return result.reservation();
    }

    private Creation createInTransaction(long userId, String key, String hash, ReservationRequest request) {
        if (!idempotency.claim(userId, key, hash)) {
            var previous = idempotency.find(userId, key);
            if (!previous.hash().equals(hash)) {
                return new Creation(null, CreationError.IDEMPOTENCY_CONFLICT, "conflict");
            }
            if (previous.errorCode() != null) {
                return new Creation(null, CreationError.valueOf(previous.errorCode()), "replayed");
            }
            return new Creation(reservations.findById(previous.reservationId()).orElseThrow().asCreated(), null, "replayed");
        }

        long eventId = request.eventId();
        int quantity = request.quantity();
        var price = reservations.holdTickets(eventId, quantity);
        if (price.isEmpty()) {
            CreationError error = reservations.eventExists(eventId)
                    ? CreationError.TICKETS_UNAVAILABLE : CreationError.EVENT_NOT_FOUND;
            idempotency.saveResult(userId, key, null, error.name());
            return new Creation(null, error, "rejected");
        }

        BigDecimal totalPrice = price.get().multiply(BigDecimal.valueOf(quantity));
        Reservation reservation = reservations.insert(userId, eventId, quantity, totalPrice, ttlMillis);
        idempotency.saveResult(userId, key, reservation.id(), null);
        return new Creation(reservation, null, "created");
    }

    public Reservation get(long userId, UUID id) {
        return reservations.findOwned(id, userId).orElseThrow(ReservationService::notFound);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Reservation> list(long userId, int page, int size) {
        return reservations.listOwned(userId, page, size);
    }

    public Reservation cancel(long userId, UUID id) {
        return transactions.run(() -> {
            Reservation reservation = lock(userId, id);
            if (reservation.status() == ReservationStatus.CANCELLED) {
                return reservation;
            }
            Reservation cancelled = transition(id, ReservationStatus.CANCELLED);
            reservations.returnTickets(cancelled);
            return cancelled;
        });
    }

    public Payment pay(long userId, UUID id) {
        return transactions.run(() -> {
            Reservation reservation = lock(userId, id);
            if (reservation.status() == ReservationStatus.CONFIRMED) {
                return payments.get(id);
            }
            Reservation confirmed = transition(id, ReservationStatus.CONFIRMED);
            return payments.simulate(id, confirmed.totalPrice());
        });
    }

    boolean expireNext() {
        return transactions.run(() -> reservations.lockNextExpired()
                .flatMap(id -> reservations.transition(id, ReservationStatus.EXPIRED))
                .map(reservation -> {
                    reservations.returnTickets(reservation);
                    return true;
                }).orElse(false));
    }

    private Reservation lock(long userId, UUID id) {
        return reservations.lockOwned(id, userId).orElseThrow(ReservationService::notFound);
    }

    private Reservation transition(UUID id, ReservationStatus target) {
        return reservations.transition(id, target).orElseThrow(() ->
                new ApiException(HttpStatus.CONFLICT, "RESERVATION_INACTIVE",
                        "Бронь уже завершена или истекла"));
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "RESERVATION_NOT_FOUND", "Бронь не найдена");
    }

    private static String hash(ReservationRequest request) {
        String body = request.eventId() + ":" + request.quantity();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private record Creation(Reservation reservation, CreationError error, String outcome) {
    }

    private enum CreationError {
        IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, "Ключ уже использован с другими параметрами"),
        EVENT_NOT_FOUND(HttpStatus.NOT_FOUND, "Мероприятие не найдено"),
        TICKETS_UNAVAILABLE(HttpStatus.CONFLICT, "Билеты недоступны");

        private final HttpStatus status;
        private final String message;

        CreationError(HttpStatus status, String message) {
            this.status = status;
            this.message = message;
        }

        ApiException exception() {
            return new ApiException(status, name(), message);
        }
    }
}
