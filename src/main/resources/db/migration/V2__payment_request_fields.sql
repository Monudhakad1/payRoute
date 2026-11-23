-- Phase 2: what the merchant asked for, and the fingerprint used to detect a reused key
-- carrying a different body.
ALTER TABLE payments
    ADD COLUMN order_id       VARCHAR(64) NOT NULL,
    ADD COLUMN payment_method VARCHAR(20) NOT NULL,
    ADD COLUMN bank           VARCHAR(20) NOT NULL,
    ADD COLUMN request_hash   CHAR(64)    NOT NULL;
