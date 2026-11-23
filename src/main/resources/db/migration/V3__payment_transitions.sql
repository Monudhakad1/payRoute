-- Phase 3: every status change, in order. Written by PaymentStateMachine only.
CREATE TABLE payment_transitions (
    id          BIGINT       AUTO_INCREMENT PRIMARY KEY,
    payment_id  BIGINT       NOT NULL,
    seq         INT          NOT NULL,
    from_status VARCHAR(20)  NULL,
    to_status   VARCHAR(20)  NOT NULL,
    reason      VARCHAR(40)  NOT NULL,
    detail      VARCHAR(255) NULL,
    occurred_at DATETIME(3)  NOT NULL,
    CONSTRAINT uk_transitions_payment_seq UNIQUE (payment_id, seq),
    CONSTRAINT fk_transitions_payment FOREIGN KEY (payment_id) REFERENCES payments (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin;
