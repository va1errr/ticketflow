package com.ticketflow.reservation;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import javax.crypto.SecretKey;

import com.ticketflow.TicketFlowApplication;
import com.ticketflow.common.ApiException;
import io.jsonwebtoken.Jwts;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TicketFlowTest {
    private static final SecretKey jwtKey = Jwts.SIG.HS256.key().build();
    private static final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");
    private ConfigurableApplicationContext app;
    private JdbcClient jdbc;
    private ReservationService reservations;
    private ReservationTransactions transactions;
    private JsonMapper json;
    private int port;

    @BeforeAll
    void start() {
        postgres.start();
        app = startInstance();
        jdbc = app.getBean(JdbcClient.class);
        reservations = app.getBean(ReservationService.class);
        transactions = app.getBean(ReservationTransactions.class);
        json = app.getBean(JsonMapper.class);
        port = app.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
    }

    @AfterAll
    void stop() {
        try {
            if (app != null) {
                app.close();
            }
        } finally {
            postgres.stop();
        }
    }

    private ConfigurableApplicationContext startInstance() {
        return startInstance(false);
    }

    private ConfigurableApplicationContext startInstance(boolean expirationEnabled) {
        return new SpringApplicationBuilder(TicketFlowApplication.class).run(
                "--server.port=0", "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword(),
                "--ticketflow.reservation.expiration-enabled=" + expirationEnabled,
                "--ticketflow.reservation.expiration-delay=PT0.05S",
                "--ticketflow.admin.email=admin@ticketflow.test",
                "--ticketflow.admin.password=test-admin-password",
                "--ticketflow.jwt.secret=" + HexFormat.of().formatHex(jwtKey.getEncoded()));
    }

    @Test
    void oneThousandRequestsCannotOversellAnEvent() throws Exception {
        long event = event(100);
        String buyer = token("register", UUID.randomUUID() + "@ticketflow.test", "buyer-password");
        String body = "{\"eventId\":%d,\"quantity\":1}".formatted(event);
        var results = parallel(1_000, index -> {
            HttpRequest request = request("POST", "/reservations", body, buyer, "load-" + index);
            var response = http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).join();
            if (response.statusCode() == 201) {
                return "CREATED";
            }
            assertThat(response.statusCode()).isEqualTo(409);
            return read(response).path("code").asText();
        });

        assertThat(results.stream().filter("CREATED"::equals)).hasSize(100);
        assertThat(results.stream().filter("TICKETS_UNAVAILABLE"::equals)).hasSize(900);
        assertThat(available(event)).isZero();
        assertThat(countReservations(event)).isEqualTo(100);
        assertCapacity(event);
    }

    @Test
    void identicalParallelRequestsReplayTheOriginalResponse() throws Exception {
        long event = event(3);
        long user = user();
        var request = new ReservationRequest(event, 2);
        var results = parallel(12, index -> reservations.create(user, "same-key", request));

        Reservation original = results.getFirst();
        assertThat(results).containsOnly(original);
        assertThat(available(event)).isEqualTo(1);
        assertThatThrownBy(() -> reservations.create(user, "same-key", new ReservationRequest(event, 1)))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.code()).isEqualTo("IDEMPOTENCY_CONFLICT"));

        assertThat(reservations.cancel(user, original.id()).status()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(reservations.cancel(user, original.id()).status()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(reservations.create(user, "same-key", request)).isEqualTo(original);
        assertThat(available(event)).isEqualTo(3);
        assertCapacity(event);
    }

    @Test
    void idempotencyPersistsBusinessRejections() {
        long event = event(1);
        long user = user();
        var request = new ReservationRequest(event, 1);
        Reservation hold = reservations.create(user, "hold", request);

        assertThatThrownBy(() -> reservations.create(user, "rejected", request))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.code()).isEqualTo("TICKETS_UNAVAILABLE"));
        reservations.cancel(user, hold.id());
        assertThatThrownBy(() -> reservations.create(user, "rejected", request))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.code()).isEqualTo("TICKETS_UNAVAILABLE"));
        assertThat(reservations.create(user, "new", request).status()).isEqualTo(ReservationStatus.PENDING);
        assertCapacity(event);
    }

    @Test
    void bookingMetricsDistinguishNewRequestsFromReplays() throws Exception {
        String admin = token("login", "admin@ticketflow.test", "test-admin-password");
        String buyer = token("register", UUID.randomUUID() + "@ticketflow.test", "buyer-password");
        long event = event(1);
        String body = "{\"eventId\":%d,\"quantity\":1}".formatted(event);
        double createdBefore = bookingCount("created");
        double rejectedBefore = bookingCount("rejected");
        double replayedBefore = bookingCount("replayed");
        double conflictsBefore = bookingCount("conflict");

        assertThat(send("POST", "/reservations", body, buyer, "last").statusCode()).isEqualTo(201);
        assertThat(send("POST", "/reservations", body, buyer, "last").statusCode()).isEqualTo(201);
        assertThat(send("POST", "/reservations", body, buyer, "sold-out").statusCode()).isEqualTo(409);
        assertThat(send("POST", "/reservations", body, buyer, "sold-out").statusCode()).isEqualTo(409);
        String changed = "{\"eventId\":%d,\"quantity\":2}".formatted(event);
        assertThat(send("POST", "/reservations", changed, buyer, "last").statusCode()).isEqualTo(409);

        assertThat(bookingCount("created")).isEqualTo(createdBefore + 1);
        assertThat(bookingCount("rejected")).isEqualTo(rejectedBefore + 1);
        assertThat(bookingCount("replayed")).isEqualTo(replayedBefore + 2);
        assertThat(bookingCount("conflict")).isEqualTo(conflictsBefore + 1);
        var metrics = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                + "/actuator/metrics/ticketflow.reservations.requests?tag=outcome:replayed"));
        assertThat(http.send(metrics.build(), HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(401);
        metrics.setHeader("Authorization", "Bearer " + buyer);
        assertThat(http.send(metrics.build(), HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
        metrics.setHeader("Authorization", "Bearer " + admin);
        var response = http.send(metrics.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(read(response).path("measurements").get(0).path("value").asDouble()).isEqualTo(replayedBefore + 2);
    }

    @Test
    void failedInsertRollsBackTicketsAndTheIdempotencyKey() {
        long event = event(2);
        long user = user();
        double before = bookingCount("created");
        jdbc.sql("ALTER TABLE reservations ADD CONSTRAINT failing_event CHECK (event_id <> " + event + ")").update();
        try {
            assertThatThrownBy(() -> reservations.create(user, "rollback", new ReservationRequest(event, 1)))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(bookingCount("created")).isEqualTo(before);
            assertThat(available(event)).isEqualTo(2);
            assertThat(countReservations(event)).isZero();
            assertThat(jdbc.sql("SELECT count(*) FROM idempotency_keys WHERE user_id = :id")
                    .param("id", user).query(Long.class).single()).isZero();
        } finally {
            jdbc.sql("ALTER TABLE reservations DROP CONSTRAINT failing_event").update();
        }

        reservations.create(user, "rollback", new ReservationRequest(event, 1));
        assertThat(available(event)).isEqualTo(1);
        assertCapacity(event);
    }

    @Test
    void paymentAndCancellationCompeteForTheSameReservation() throws Exception {
        long event = event(1);
        long user = user();
        Reservation hold = reservations.create(user, "race", new ReservationRequest(event, 1));

        var results = parallel(2, index -> {
            try {
                return index == 0 ? reservations.pay(user, hold.id()).status()
                        : reservations.cancel(user, hold.id()).status().name();
            } catch (ApiException exception) {
                return exception.code();
            }
        });

        assertThat(results).contains("RESERVATION_INACTIVE");
        var state = reservations.get(user, hold.id()).status();
        assertThat(state).isIn(ReservationStatus.CONFIRMED, ReservationStatus.CANCELLED);
        if (state == ReservationStatus.CONFIRMED) {
            assertThat(results).contains("SUCCESS");
            assertThat(reservations.pay(user, hold.id())).isEqualTo(reservations.pay(user, hold.id()));
            assertThat(countPayments(hold.id())).isEqualTo(1);
            assertThat(available(event)).isZero();
        } else {
            assertThat(results).contains("CANCELLED");
            assertThat(countPayments(hold.id())).isZero();
            assertThat(available(event)).isEqualTo(1);
        }
        assertCapacity(event);
    }

    @Test
    void failedPaymentInsertRollsBackConfirmation() {
        long event = event(1);
        long user = user();
        Reservation hold = reservations.create(user, "payment-rollback", new ReservationRequest(event, 1));
        jdbc.sql("ALTER TABLE payments ADD CONSTRAINT failing_payment CHECK (reservation_id <> '" + hold.id() + "')")
                .update();
        try {
            assertThatThrownBy(() -> reservations.pay(user, hold.id())).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(reservations.get(user, hold.id()).status()).isEqualTo(ReservationStatus.PENDING);
        } finally {
            jdbc.sql("ALTER TABLE payments DROP CONSTRAINT failing_payment").update();
        }
        assertThat(reservations.pay(user, hold.id()).status()).isEqualTo("SUCCESS");
        assertThat(countPayments(hold.id())).isEqualTo(1);
        assertCapacity(event);
    }

    @Test
    void twoInstancesHandleTheSameExpirationAndIdempotencyKey() throws Exception {
        long event = event(2);
        long user = user();

        try (var second = startInstance()) {
            var other = second.getBean(ReservationService.class);
            var duplicates = parallel(2, index -> (index == 0 ? reservations : other)
                    .create(user, "multi-instance", new ReservationRequest(event, 2)));
            assertThat(duplicates).containsOnly(duplicates.getFirst());
            Reservation hold = duplicates.getFirst();
            jdbc.sql("UPDATE reservations SET expires_at = clock_timestamp() - interval '1 second' WHERE id = :id")
                    .param("id", hold.id()).update();
            var outcomes = parallel(3, index -> {
                if (index != 2) {
                    return Boolean.toString((index == 0 ? reservations : other).expireNext());
                }
                try {
                    return other.pay(user, hold.id()).status();
                } catch (ApiException exception) {
                    return exception.code();
                }
            });
            assertThat(outcomes.get(2)).isEqualTo("RESERVATION_INACTIVE");
            long expired = outcomes.subList(0, 2).stream().filter("true"::equals).count();
            assertThat(expired).isLessThanOrEqualTo(1);
            assertThat(other.expireNext()).isEqualTo(expired == 0);
            assertThat(reservations.expireNext()).isFalse();
            assertThat(reservations.get(user, hold.id()).status()).isEqualTo(ReservationStatus.EXPIRED);
            assertThat(countPayments(hold.id())).isZero();
            assertThat(available(event)).isEqualTo(2);
            assertCapacity(event);
        }
    }

    @Test
    void scheduledExpirationProcessesAnOverdueReservationAtStartup() throws Exception {
        long event = event(1);
        long user = user();
        Reservation hold = reservations.create(user, "overdue", new ReservationRequest(event, 1));
        jdbc.sql("UPDATE reservations SET expires_at = clock_timestamp() - interval '1 second' WHERE id = :id")
                .param("id", hold.id()).update();

        try (var instance = startInstance(true)) {
            Instant deadline = Instant.now().plusSeconds(5);
            while (reservations.get(user, hold.id()).status() == ReservationStatus.PENDING
                    && Instant.now().isBefore(deadline)) {
                Thread.sleep(20);
            }
            assertThat(reservations.get(user, hold.id()).status()).isEqualTo(ReservationStatus.EXPIRED);
            assertThat(available(event)).isEqualTo(1);
            assertCapacity(event);
        }
    }

    @Test
    void deadlockRestartsTheEntireTransaction() throws Exception {
        List<Long> events = List.of(event(1), event(1));
        CountDownLatch firstUpdates = new CountDownLatch(2);
        AtomicInteger attempts = new AtomicInteger();

        assertThat(parallel(2, index -> {
            AtomicInteger local = new AtomicInteger();
            return transactions.run(() -> {
                attempts.incrementAndGet();
                updateVersion(events.get(index));
                if (local.getAndIncrement() == 0) {
                    firstUpdates.countDown();
                    await(firstUpdates);
                }
                updateVersion(events.get(1 - index));
                return true;
            });
        })).containsOnly(true);

        assertThat(attempts.get()).isEqualTo(3);
        assertThat(jdbc.sql("SELECT version FROM events WHERE id IN (:ids)")
                .param("ids", events).query(Long.class).list()).containsExactly(2L, 2L);
    }

    @Test
    void invalidParametersAndMissingKeyReturnProblemDetails() throws Exception {
        String buyer = token("register", UUID.randomUUID() + "@ticketflow.test", "buyer-password");
        var responses = List.of(
                send("GET", "/events?page=first", null, null, null),
                send("GET", "/reservations/invalid-id", null, buyer, null),
                send("POST", "/reservations", "{\"eventId\":1,\"quantity\":1}", buyer, null));

        for (var response : responses) {
            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(response.headers().firstValue("Content-Type").orElseThrow())
                    .startsWith("application/problem+json");
            assertThat(read(response).path("code").asText()).isEqualTo("INVALID_REQUEST");
        }
    }

    @Test
    void httpWorkflowChecksRolesOwnershipAndAResponseLostAfterCommit() throws Exception {
        String admin = token("login", "admin@ticketflow.test", "test-admin-password");
        String buyer = token("register", UUID.randomUUID() + "@ticketflow.test", "buyer-password");
        String stranger = token("register", UUID.randomUUID() + "@ticketflow.test", "other-password");
        String eventBody = """
                {"title":"Jazz 100%%","description":"Вечер джаза","location":"Казань",
                 "startsAt":"%s","capacity":2,"price":1200}
                """.formatted(Instant.now().plus(Duration.ofDays(1)));
        assertThat(send("POST", "/admin/events", eventBody, buyer, null).statusCode()).isEqualTo(403);
        assertThat(send("POST", "/admin/events", eventBody, null, null).statusCode()).isEqualTo(401);
        assertThat(send("POST", "/admin/events", eventBody, "invalid.jwt.token", null).statusCode()).isEqualTo(401);

        String expired = Jwts.builder().issuer("ticketflow").subject("1").claim("role", "ADMIN")
                .expiration(Date.from(Instant.now().minusSeconds(1))).signWith(jwtKey).compact();
        assertThat(send("POST", "/admin/events", eventBody, expired, null).statusCode()).isEqualTo(401);

        var draft = send("POST", "/admin/events", eventBody, admin, null);
        assertThat(draft.statusCode()).isEqualTo(201);
        long event = read(draft).path("id").asLong();
        assertThat(send("GET", "/events/" + event, null, null, null).statusCode()).isEqualTo(404);
        assertThat(send("PATCH", "/admin/events/" + event, "{\"capacity\":3}", admin, null).statusCode()).isEqualTo(200);
        assertThat(send("POST", "/admin/events/" + event + "/open", null, admin, null).statusCode()).isEqualTo(200);
        assertThat(send("PATCH", "/admin/events/" + event, "{\"capacity\":2}", admin, null).statusCode()).isEqualTo(409);
        var listing = read(send("GET", "/events?q=Jazz%20100%25", null, null, null));
        assertThat(listing.path("items").get(0).path("id").asLong()).isEqualTo(event);
        assertThat(send("POST", "/reservations", "{\"eventId\":" + event + ",\"quantity\":-1}", buyer, "bad")
                .statusCode()).isEqualTo(400);

        String request = "{\"eventId\":" + event + ",\"quantity\":2}";
        assertThat(http.send(request("POST", "/reservations", request, buyer, "lost"), HttpResponse.BodyHandlers.discarding())
                .statusCode()).isEqualTo(201);
        var replay = send("POST", "/reservations", request, buyer, "lost");
        assertThat(replay.statusCode()).isEqualTo(201);
        String id = read(replay).path("id").asText();
        assertThat(countReservations(event)).isEqualTo(1);
        assertThat(send("GET", "/reservations/" + id, null, stranger, null).statusCode()).isEqualTo(404);
        assertThat(send("POST", "/reservations/" + id + "/cancel", null, stranger, null).statusCode()).isEqualTo(404);
        assertThat(send("POST", "/reservations/" + id + "/pay", null, stranger, null).statusCode()).isEqualTo(404);
        var payment = send("POST", "/reservations/" + id + "/pay", null, buyer, null);
        assertThat(payment.statusCode()).isEqualTo(200);
        assertThat(read(payment).path("status").asText()).isEqualTo("SUCCESS");
        assertThat(read(send("POST", "/reservations/" + id + "/pay", null, buyer, null))).isEqualTo(read(payment));
        assertThat(read(send("GET", "/reservations/me", null, buyer, null)).path("total").asInt()).isEqualTo(1);

        var stats = read(send("GET", "/admin/events/" + event + "/statistics", null, admin, null));
        assertThat(stats.path("availableTickets").asInt()).isEqualTo(1);
        assertThat(stats.path("soldTickets").asInt()).isEqualTo(2);
        assertThat(stats.path("revenue").decimalValue()).isEqualByComparingTo("2400.00");
        assertThat(read(send("GET", "/admin/events/" + event + "/reservations", null, admin, null))
                .path("total").asInt()).isEqualTo(1);
        assertThat(send("POST", "/admin/events/" + event + "/close", null, admin, null).statusCode()).isEqualTo(200);
        assertThat(send("POST", "/reservations", request, buyer, "closed").statusCode()).isEqualTo(409);
        assertCapacity(event);
    }

    private double bookingCount(String outcome) {
        return app.getBean(MeterRegistry.class).counter("ticketflow.reservations.requests", "outcome", outcome).count();
    }

    private long event(int capacity) {
        return jdbc.sql("""
                INSERT INTO events (title, description, location, starts_at, capacity, available_tickets, price, status)
                VALUES ('Test', '', 'Test', clock_timestamp() + interval '1 day', :capacity, :capacity, 10, 'OPEN')
                RETURNING id
                """).param("capacity", capacity).query(Long.class).single();
    }

    private long user() {
        return jdbc.sql("INSERT INTO users (email, password_hash, role) VALUES (:email, '', 'USER') RETURNING id")
                .param("email", UUID.randomUUID() + "@ticketflow.test").query(Long.class).single();
    }

    private int available(long event) {
        return jdbc.sql("SELECT available_tickets FROM events WHERE id = :id")
                .param("id", event).query(Integer.class).single();
    }

    private long countReservations(long event) {
        return jdbc.sql("SELECT count(*) FROM reservations WHERE event_id = :id")
                .param("id", event).query(Long.class).single();
    }

    private long countPayments(UUID id) {
        return jdbc.sql("SELECT count(*) FROM payments WHERE reservation_id = :id")
                .param("id", id).query(Long.class).single();
    }

    private void assertCapacity(long event) {
        assertThat(jdbc.sql("""
                SELECT capacity = available_tickets + (
                    SELECT coalesce(sum(quantity), 0) FROM reservations
                    WHERE event_id = :id AND status IN ('PENDING', 'CONFIRMED')
                ) FROM events WHERE id = :id
                """).param("id", event).query(Boolean.class).single()).isTrue();
    }

    private void updateVersion(long id) {
        jdbc.sql("UPDATE events SET version = version + 1 WHERE id = :id").param("id", id).update();
    }

    private String token(String endpoint, String email, String password) throws Exception {
        var response = send("POST", "/auth/" + endpoint,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password), null, null);
        assertThat(response.statusCode()).isIn(200, 201);
        return read(response).path("accessToken").asText();
    }

    private JsonNode read(HttpResponse<String> response) {
        return json.readTree(response.body());
    }

    private HttpResponse<String> send(String method, String path, String body, String token, String key)
            throws Exception {
        return http.send(request(method, path, body, token, key), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest request(String method, String path, String body, String token, String key) {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(10));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        if (key != null) {
            builder.header("Idempotency-Key", key);
        }
        if (body == null) {
            return builder.method(method, HttpRequest.BodyPublishers.noBody()).build();
        }
        return builder.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private static <T> List<T> parallel(int count, IntFunction<T> operation) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(Math.min(count, 32))) {
            var futures = new ArrayList<Future<T>>();
            for (int index = 0; index < count; index++) {
                int input = index;
                futures.add(executor.submit(() -> {
                    await(start);
                    return operation.apply(input);
                }));
            }
            start.countDown();
            var results = new ArrayList<T>();
            for (var future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Истекло время ожидания параллельной операции");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
