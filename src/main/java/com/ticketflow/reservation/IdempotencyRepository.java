package com.ticketflow.reservation;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class IdempotencyRepository {
    private final JdbcClient jdbc;

    IdempotencyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    boolean claim(long userId, String key, String hash) {
        return jdbc.sql("""
                INSERT INTO idempotency_keys (user_id, operation, request_key, request_hash)
                VALUES (:userId, 'CREATE_RESERVATION', :key, :hash)
                ON CONFLICT (user_id, operation, request_key) DO NOTHING
                """).param("userId", userId).param("key", key).param("hash", hash).update() == 1;
    }

    SavedResult find(long userId, String key) {
        return jdbc.sql("""
                SELECT request_hash, reservation_id, error_code FROM idempotency_keys
                WHERE user_id = :userId AND operation = 'CREATE_RESERVATION' AND request_key = :key
                """).param("userId", userId).param("key", key)
                .query((row, index) -> new SavedResult(row.getString("request_hash"),
                        row.getObject("reservation_id", UUID.class), row.getString("error_code"))).single();
    }

    void saveResult(long userId, String key, UUID id, String error) {
        jdbc.sql("""
                UPDATE idempotency_keys SET reservation_id = :id, error_code = :error
                WHERE user_id = :userId AND operation = 'CREATE_RESERVATION' AND request_key = :key
                """).param("userId", userId).param("key", key).param("id", id).param("error", error).update();
    }

    record SavedResult(String hash, UUID reservationId, String errorCode) {
    }
}
