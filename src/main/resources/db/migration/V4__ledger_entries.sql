-- Phase 4: double-entry ledger. Append-only, enforced by the database, not by convention.
CREATE TABLE ledger_entries (
    id           BIGINT      AUTO_INCREMENT PRIMARY KEY,
    payment_id   BIGINT      NOT NULL,
    entry_type   VARCHAR(20) NOT NULL,
    account      VARCHAR(60) NOT NULL,
    debit_minor  BIGINT      NOT NULL DEFAULT 0,
    credit_minor BIGINT      NOT NULL DEFAULT 0,
    created_at   DATETIME(3) NOT NULL,
    -- One settlement and at most one refund per payment and account: a second write for
    -- the same payment is rejected even if application code is wrong.
    CONSTRAINT uk_ledger_payment_type_account UNIQUE (payment_id, entry_type, account),
    -- Exactly one side of each leg carries money, and never a negative amount.
    CONSTRAINT ck_ledger_one_sided CHECK (
        debit_minor >= 0 AND credit_minor >= 0 AND ((debit_minor = 0) <> (credit_minor = 0))),
    CONSTRAINT fk_ledger_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    INDEX ix_ledger_payment (payment_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin;

CREATE TRIGGER ledger_entries_no_update BEFORE UPDATE ON ledger_entries FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ledger_entries is append-only';

CREATE TRIGGER ledger_entries_no_delete BEFORE DELETE ON ledger_entries FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ledger_entries is append-only';
