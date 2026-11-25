-- Phases 5 and 7: one row per gateway call, written BEFORE the call is made, so that a
-- crash mid-call still leaves the gateway and reference needed to ask what happened.
CREATE TABLE payment_attempts (
    id             BIGINT      AUTO_INCREMENT PRIMARY KEY,
    payment_id     BIGINT      NOT NULL,
    attempt_no     INT         NOT NULL,
    gateway        VARCHAR(20) NOT NULL,
    reference      VARCHAR(64) NOT NULL,
    status         VARCHAR(24) NOT NULL,
    outcome_code   VARCHAR(40) NULL,
    gateway_txn_id VARCHAR(64) NULL,
    latency_ms     INT         NULL,
    created_at     DATETIME(3) NOT NULL,
    updated_at     DATETIME(3) NOT NULL,
    CONSTRAINT uk_attempts_reference UNIQUE (reference),
    CONSTRAINT uk_attempts_payment_no UNIQUE (payment_id, attempt_no),
    -- A gateway reporting the same transaction id twice is detected, not double-recorded.
    CONSTRAINT uk_attempts_gateway_txn UNIQUE (gateway, gateway_txn_id),
    CONSTRAINT fk_attempts_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    INDEX ix_attempts_created (created_at),
    INDEX ix_attempts_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin;

-- Unknown-state resolution: when to ask the gateway next, and how often it has been asked.
ALTER TABLE payments
    ADD COLUMN poll_count   INT         NOT NULL DEFAULT 0,
    ADD COLUMN next_poll_at DATETIME(3) NULL,
    ADD INDEX ix_payments_status_poll (status, next_poll_at),
    ADD INDEX ix_payments_status_updated (status, updated_at);
