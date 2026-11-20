-- Money is a BIGINT in minor units (paise). Timestamps are written by the application in UTC.
-- utf8mb4_bin: idempotency keys and public ids are compared byte-for-byte, so "abc" and "ABC"
-- are different keys rather than a false duplicate.
CREATE TABLE payments (
    id              BIGINT       AUTO_INCREMENT PRIMARY KEY,
    public_id       VARCHAR(40)  NOT NULL,
    amount_minor    BIGINT       NOT NULL,
    currency        CHAR(3)      NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    gateway         VARCHAR(20)  NULL,
    idempotency_key VARCHAR(100) NOT NULL,
    version         INT          NOT NULL DEFAULT 0,
    created_at      DATETIME(3)  NOT NULL,
    updated_at      DATETIME(3)  NOT NULL,
    CONSTRAINT uk_payments_public_id       UNIQUE (public_id),
    CONSTRAINT uk_payments_idempotency_key UNIQUE (idempotency_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin;
