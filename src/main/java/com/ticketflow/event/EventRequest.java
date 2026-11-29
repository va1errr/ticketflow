package com.ticketflow.event;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record EventRequest(
        @Size(max = 200) @Pattern(regexp = "(?Us).*\\S.*") String title,
        @Size(max = 4000) String description,
        @Size(max = 200) @Pattern(regexp = "(?Us).*\\S.*") String location,
        @Future Instant startsAt,
        @Positive Integer capacity,
        @PositiveOrZero @Digits(integer = 7, fraction = 2) @DecimalMax("9999999.99") BigDecimal price
) {
}
