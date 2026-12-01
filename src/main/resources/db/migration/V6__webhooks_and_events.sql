-- Phase 8: merchant webhook deliveries with retry state, and consumer-side deduplication.
CREATE TABLE webhook_deliveries (
    id                BIGINT       AUTO_INCREMENT PRIMARY KEY,
    event_id          VARCHAR(80)  NOT NULL,
    payment_public_id VARCHAR(40)  NOT NULL,
    event_type        VARCHAR(40)  NOT NULL,
    payload           TEXT         NOT NULL,
    status            VARCHAR(20)  NOT NULL,
    attempts          INT          NOT NULL DEFAULT 0,
    next_attempt_at   DATETIME(3)  NOT NULL,
    last_status_code  INT          NULL,
    last_error        VARCHAR(255) NULL,
    created_at        DATETIME(3)  NOT NULL,
    updated_at        DATETIME(3)  NOT NULL,
    CONSTRAINT uk_webhook_event UNIQUE (event_id),
    INDEX ix_webhook_due (status, next_attempt_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin;

CREATE TABLE processed_events (
    consumer     VARCHAR(40) NOT NULL,
    event_id     VARCHAR(80) NOT NULL,
    processed_at DATETIME(3) NOT NULL,
    PRIMARY KEY (consumer, event_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin;
