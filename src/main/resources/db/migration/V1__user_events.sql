CREATE TABLE users (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email VARCHAR(254) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(16) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),

    CHECK (role IN ('USER', 'ADMIN'))
);

CREATE TABLE events (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    title VARCHAR(200) NOT NULL,
    description TEXT NOT NULL,
    location VARCHAR(200) NOT NULL,
    starts_at TIMESTAMPTZ NOT NULL,
    capacity INTEGER NOT NULL,
    available_tickets INTEGER NOT NULL,
    price NUMERIC(12, 2) NOT NULL,
    status VARCHAR(16) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),

    CHECK (capacity > 0),
    CHECK (available_tickets BETWEEN 0 AND capacity),
    CHECK (price BETWEEN 0 AND 9999999.99),
    CHECK (status IN ('DRAFT', 'OPEN', 'CLOSED')),
    CHECK (version >= 0)
);