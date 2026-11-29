package com.ticketflow.lab;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

final class JdbcReservationLab {
    private static final int MAX_ATTEMPTS = 16;

    private final String url;
    private final String username;
    private final String password;

    JdbcReservationLab(String url, String username, String password) {
        this.url = url;
        this.username = username;
        this.password = password;
    }

    Connection connect() throws SQLException {
        return DriverManager.getConnection(url, username, password);
    }

    void createTables() throws SQLException {
        try (var connection = connect(); var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE SCHEMA IF NOT EXISTS ticketflow_lab;
                    CREATE TABLE IF NOT EXISTS ticketflow_lab.events (
                        id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                        capacity INTEGER NOT NULL,
                        available INTEGER NOT NULL CHECK (available BETWEEN 0 AND capacity),
                        version BIGINT NOT NULL DEFAULT 0
                    );
                    CREATE TABLE IF NOT EXISTS ticketflow_lab.reservations (
                        id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                        event_id BIGINT NOT NULL REFERENCES ticketflow_lab.events (id)
                    )
                    """);
        }
    }

    long createEvent(int capacity) throws SQLException {
        try (var connection = connect(); var statement = connection.prepareStatement("""
                INSERT INTO ticketflow_lab.events (capacity, available) VALUES (?, ?) RETURNING id
                """)) {
            statement.setInt(1, capacity);
            statement.setInt(2, capacity);
            try (var row = statement.executeQuery()) {
                row.next();
                return row.getLong(1);
            }
        }
    }

    Booking reserve(Connection connection, long event, Strategy strategy, Runnable afterRead, Runnable afterUpdate)
            throws SQLException {
        connection.setAutoCommit(false);
        try {
            for (int conflicts = 0; conflicts < MAX_ATTEMPTS; conflicts++) {
                Outcome result = decrease(connection, event, strategy, afterRead);
                if (result == Outcome.CONFLICT) {
                    connection.rollback();
                    continue;
                }
                if (result == Outcome.CREATED) {
                    afterUpdate.run();
                    try (var statement = connection.prepareStatement("""
                            INSERT INTO ticketflow_lab.reservations (event_id) VALUES (?)
                            """)) {
                        statement.setLong(1, event);
                        statement.executeUpdate();
                    }
                }
                connection.commit();
                return new Booking(result, conflicts);
            }
            return new Booking(Outcome.CONFLICT, MAX_ATTEMPTS);
        } catch (SQLException | RuntimeException exception) {
            try {
                connection.rollback();
            } catch (SQLException rollback) {
                exception.addSuppressed(rollback);
            }
            throw exception;
        }
    }

    private Outcome decrease(Connection connection, long event, Strategy strategy, Runnable afterRead)
            throws SQLException {
        if (strategy == Strategy.ATOMIC) {
            try (var statement = connection.prepareStatement("""
                    UPDATE ticketflow_lab.events SET available = available - 1 WHERE id = ? AND available > 0
                    """)) {
                statement.setLong(1, event);
                return statement.executeUpdate() == 1 ? Outcome.CREATED : Outcome.UNAVAILABLE;
            }
        }

        String select = "SELECT available, version FROM ticketflow_lab.events WHERE id = ?";
        if (strategy == Strategy.PESSIMISTIC) {
            select += " FOR UPDATE";
        }
        int available;
        long version;
        try (var statement = connection.prepareStatement(select)) {
            statement.setLong(1, event);
            try (var row = statement.executeQuery()) {
                if (!row.next() || row.getInt("available") == 0) {
                    return Outcome.UNAVAILABLE;
                }
                available = row.getInt("available");
                version = row.getLong("version");
            }
        }

        afterRead.run();
        String update = "UPDATE ticketflow_lab.events SET available = ?, version = version + 1 WHERE id = ?";
        if (strategy == Strategy.OPTIMISTIC) {
            update += " AND version = ?";
        }
        try (var statement = connection.prepareStatement(update)) {
            statement.setInt(1, available - 1);
            statement.setLong(2, event);
            if (strategy == Strategy.OPTIMISTIC) {
                statement.setLong(3, version);
            }
            return statement.executeUpdate() == 1 ? Outcome.CREATED : Outcome.CONFLICT;
        }
    }

    Stock stock(long event) throws SQLException {
        try (var connection = connect(); var statement = connection.prepareStatement("""
                SELECT capacity, available, (SELECT count(*) FROM ticketflow_lab.reservations WHERE event_id = e.id)
                FROM ticketflow_lab.events e WHERE e.id = ?
                """)) {
            statement.setLong(1, event);
            try (var row = statement.executeQuery()) {
                row.next();
                return new Stock(row.getInt(1), row.getInt(2), row.getInt(3));
            }
        }
    }

    enum Strategy {
        NAIVE, ATOMIC, PESSIMISTIC, OPTIMISTIC
    }

    enum Outcome {
        CREATED, UNAVAILABLE, CONFLICT
    }

    record Booking(Outcome outcome, int conflicts) {
    }

    record Stock(int capacity, int available, int reserved) {
        boolean consistent() {
            return capacity == available + reserved;
        }
    }
}
