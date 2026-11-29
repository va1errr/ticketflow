package com.ticketflow.event;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "events")
public class Event {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String title;
    private String description;
    private String location;
    private Instant startsAt;
    private int capacity;

    private int availableTickets;

    private BigDecimal price;

    @Enumerated(EnumType.STRING)
    private EventStatus status;

    @Version
    private long version;

    protected Event() {
    }

    Event(EventRequest request) {
        this.title = request.title().strip();
        this.description = request.description().strip();
        this.location = request.location().strip();
        this.startsAt = request.startsAt();
        this.capacity = request.capacity();
        this.availableTickets = request.capacity();
        this.price = request.price();
        this.status = EventStatus.DRAFT;
    }

    void changeDetails(EventRequest request) {
        if (request.title() != null) {
            title = request.title().strip();
        }
        if (request.description() != null) {
            description = request.description().strip();
        }
        if (request.location() != null) {
            location = request.location().strip();
        }
        if (request.startsAt() != null) {
            startsAt = request.startsAt();
        }
        if (request.price() != null) {
            price = request.price();
        }
    }

    void changeCapacity(int capacity) {
        this.capacity = capacity;
        this.availableTickets = capacity;
    }

    void changeStatus(EventStatus status) {
        this.status = status;
    }

    public Long getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public String getLocation() {
        return location;
    }

    public Instant getStartsAt() {
        return startsAt;
    }

    public int getCapacity() {
        return capacity;
    }

    public int getAvailableTickets() {
        return availableTickets;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public EventStatus getStatus() {
        return status;
    }
}
