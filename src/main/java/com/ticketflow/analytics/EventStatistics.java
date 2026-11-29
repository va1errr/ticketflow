package com.ticketflow.analytics;

import java.math.BigDecimal;

public record EventStatistics(long eventId, int capacity, int availableTickets, long reservedTickets,
                              long soldTickets, long reservations, BigDecimal revenue) {
}
