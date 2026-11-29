package com.ticketflow.lab;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.ticketflow.lab.JdbcReservationLab.Outcome;
import com.ticketflow.lab.JdbcReservationLab.Strategy;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdbcReservationLabTest {
    private static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");
    private static JdbcReservationLab lab;

    @BeforeAll
    static void start() throws Exception {
        postgres.start();
        lab = new JdbcReservationLab(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        lab.createTables();
    }

    @AfterAll
    static void stop() {
        postgres.stop();
    }

    @Test
    void naiveReadBeforeUpdateOversellsTheLastTicket() throws Exception {
        long event = lab.createEvent(1);
        var barrier = new CyclicBarrier(2);

        assertThat(race(event, Strategy.NAIVE, () -> {
            try {
                barrier.await(5, TimeUnit.SECONDS);
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        })).containsOnly(Outcome.CREATED);
        assertThat(lab.stock(event).reserved()).isEqualTo(2);
        assertThat(lab.stock(event).consistent()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = Strategy.class, names = "NAIVE", mode = EnumSource.Mode.EXCLUDE)
    void safeStrategiesHoldOnlyTheLastTicket(Strategy strategy) throws Exception {
        long event = lab.createEvent(1);
        assertThat(race(event, strategy, () -> {})).containsExactlyInAnyOrder(Outcome.CREATED, Outcome.UNAVAILABLE);
        assertThat(lab.stock(event).consistent()).isTrue();
    }

    @Test
    void errorBetweenStatementsRollsBackTheDecrement() throws Exception {
        long event = lab.createEvent(1);
        try (var connection = lab.connect()) {
            assertThatThrownBy(() -> lab.reserve(connection, event, Strategy.ATOMIC, () -> {}, () -> {
                throw new IllegalStateException("Проверка отката");
            })).isInstanceOf(IllegalStateException.class);
        }
        assertThat(lab.stock(event).available()).isEqualTo(1);
        assertThat(lab.stock(event).reserved()).isZero();
    }

    private static List<Outcome> race(long event, Strategy strategy, Runnable afterRead) throws Exception {
        Callable<Outcome> attempt = () -> {
            try (var connection = lab.connect()) {
                return lab.reserve(connection, event, strategy, afterRead, () -> {}).outcome();
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(attempt);
            var second = pool.submit(attempt);
            return List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
        }
    }
}
