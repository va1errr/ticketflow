package com.ticketflow.event;

import java.net.URI;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/events")
@SecurityRequirement(name = "bearerAuth")
public class AdminEventController {
    private final EventService events;

    public AdminEventController(EventService events) {
        this.events = events;
    }

    @PostMapping
    public ResponseEntity<EventResponse> create(@RequestBody @Valid EventRequest request) {
        EventResponse event = events.create(request);
        return ResponseEntity.created(URI.create("/api/v1/admin/events/" + event.id())).body(event);
    }

    @GetMapping("/{id}")
    public EventResponse get(@PathVariable @Positive long id) {
        return events.getForAdmin(id);
    }

    @PatchMapping("/{id}")
    public EventResponse edit(@PathVariable @Positive long id, @RequestBody @Valid EventRequest request) {
        return events.edit(id, request);
    }

    @PostMapping("/{id}/open")
    public EventResponse open(@PathVariable @Positive long id) {
        return events.open(id);
    }

    @PostMapping("/{id}/close")
    public EventResponse close(@PathVariable @Positive long id) {
        return events.close(id);
    }
}
