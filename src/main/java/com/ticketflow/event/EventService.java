package com.ticketflow.event;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;

import com.ticketflow.common.ApiException;
import com.ticketflow.common.PageResponse;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EventService {
    private static final Set<String> SORT_FIELDS = Set.of("startsAt", "title", "price");

    private final EventRepository events;

    public EventService(EventRepository events) {
        this.events = events;
    }

    @Transactional(readOnly = true)
    public PageResponse<EventResponse> list(String query, String location, Instant from, Instant to,
                                            int page, int size, String sort) {
        if (from != null && to != null && !from.isBefore(to)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "Дата from должна быть раньше to");
        }
        Instant now = Instant.now();
        Specification<Event> filter = (root, ignored, builder) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(builder.equal(root.get("status"), EventStatus.OPEN));
            predicates.add(builder.greaterThan(root.<Instant>get("startsAt"), now));
            if (query != null && !query.isBlank()) {
                String pattern = contains(query);
                predicates.add(builder.or(builder.like(builder.lower(root.get("title")), pattern, '\\'),
                        builder.like(builder.lower(root.get("description")), pattern, '\\')));
            }
            if (location != null && !location.isBlank()) {
                predicates.add(builder.like(builder.lower(root.get("location")), contains(location), '\\'));
            }
            if (from != null) {
                predicates.add(builder.greaterThanOrEqualTo(root.<Instant>get("startsAt"), from));
            }
            if (to != null) {
                predicates.add(builder.lessThan(root.<Instant>get("startsAt"), to));
            }
            return builder.and(predicates.toArray(Predicate[]::new));
        };
        return PageResponse.from(events.findAll(filter, PageRequest.of(page, size, parseSort(sort)))
                .map(EventResponse::from));
    }

    @Transactional(readOnly = true)
    public EventResponse get(long id) {
        return events.findById(id).filter(event -> event.getStatus() != EventStatus.DRAFT)
                .map(EventResponse::from).orElseThrow(EventService::notFound);
    }

    @Transactional(readOnly = true)
    public EventResponse getForAdmin(long id) {
        return events.findById(id).map(EventResponse::from).orElseThrow(EventService::notFound);
    }

    @Transactional
    public EventResponse create(EventRequest request) {
        if (request.title() == null || request.description() == null || request.location() == null
                || request.startsAt() == null || request.capacity() == null || request.price() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MISSING_EVENT_FIELDS",
                    "Укажите title, description, location, startsAt, capacity и price");
        }
        return EventResponse.from(events.save(new Event(request)));
    }

    @Transactional
    public EventResponse edit(long id, EventRequest request) {
        Event event = lock(id);
        boolean changeCapacity = request.capacity() != null && request.capacity() != event.getCapacity();
        if (changeCapacity && event.getStatus() != EventStatus.DRAFT) {
            throw new ApiException(HttpStatus.CONFLICT, "CAPACITY_LOCKED",
                    "Вместимость можно изменить только до открытия продаж");
        }

        event.changeDetails(request);
        if (changeCapacity) {
            event.changeCapacity(request.capacity());
        }
        return EventResponse.from(event);
    }

    @Transactional
    public EventResponse open(long id) {
        Event event = lock(id);
        if (!event.getStartsAt().isAfter(Instant.now())) {
            throw new ApiException(HttpStatus.CONFLICT, "EVENT_STARTED", "Мероприятие уже началось");
        }
        event.changeStatus(EventStatus.OPEN);
        return EventResponse.from(event);
    }

    @Transactional
    public EventResponse close(long id) {
        Event event = lock(id);
        if (event.getStatus() == EventStatus.DRAFT) {
            throw new ApiException(HttpStatus.CONFLICT, "EVENT_NOT_OPEN", "Продажи ещё не открывались");
        }
        event.changeStatus(EventStatus.CLOSED);
        return EventResponse.from(event);
    }

    private Event lock(long id) {
        return events.lockById(id).orElseThrow(EventService::notFound);
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "EVENT_NOT_FOUND", "Мероприятие не найдено");
    }

    private static Sort parseSort(String sort) {
        String[] values = sort.split(",", -1);
        if (values.length != 2 || !SORT_FIELDS.contains(values[0])
                || (!values[1].equalsIgnoreCase("asc") && !values[1].equalsIgnoreCase("desc"))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SORT", "Используйте startsAt, title или price и asc/desc");
        }
        return Sort.by(Sort.Direction.fromString(values[1]), values[0]).and(Sort.by("id"));
    }

    private static String contains(String value) {
        String escaped = value.strip().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }
}
