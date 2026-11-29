package com.ticketflow.reservation;

import java.net.URI;
import java.util.UUID;

import com.ticketflow.auth.CurrentUser;
import com.ticketflow.common.PageResponse;
import com.ticketflow.payment.Payment;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reservations")
@SecurityRequirement(name = "bearerAuth")
public class ReservationController {
    private final ReservationService reservations;

    public ReservationController(ReservationService reservations) {
        this.reservations = reservations;
    }

    @PostMapping
    public ResponseEntity<Reservation> create(
            @AuthenticationPrincipal CurrentUser user,
            @RequestHeader("Idempotency-Key") @Pattern(regexp = "[\\x21-\\x7E]{1,128}") String key,
            @RequestBody @Valid ReservationRequest request) {
        Reservation reservation = reservations.create(user.id(), key, request);
        return ResponseEntity.created(URI.create("/api/v1/reservations/" + reservation.id())).body(reservation);
    }

    @GetMapping("/me")
    public PageResponse<Reservation> list(@AuthenticationPrincipal CurrentUser user,
                                          @RequestParam(defaultValue = "0") @Min(0) int page,
                                          @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return reservations.list(user.id(), page, size);
    }

    @GetMapping("/{id}")
    public Reservation get(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        return reservations.get(user.id(), id);
    }

    @PostMapping("/{id}/cancel")
    public Reservation cancel(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        return reservations.cancel(user.id(), id);
    }

    @PostMapping("/{id}/pay")
    public Payment pay(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        return reservations.pay(user.id(), id);
    }
}
