package com.ticketflow.event;

import java.math.BigDecimal;
import java.time.Instant;

public record EventResponse(long id, String title, String description, String location, Instant startsAt,
                            int capacity, int availableTickets, BigDecimal price, EventStatus status) {
    static EventResponse from(Event event) {
        return new EventResponse(event.getId(), event.getTitle(), event.getDescription(), event.getLocation(),
                event.getStartsAt(), event.getCapacity(), event.getAvailableTickets(), event.getPrice(),
                event.getStatus());
    }
}
