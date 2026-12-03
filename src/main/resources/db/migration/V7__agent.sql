-- Phase 13: the agent proposes, a human decides, deterministic code executes.
CREATE TABLE agent_proposals (
    id              BIGINT       AUTO_INCREMENT PRIMARY KEY,
    trace_id        VARCHAR(40)  NOT NULL,
    action          VARCHAR(30)  NOT NULL,
    target          VARCHAR(60)  NOT NULL,
    rationale       TEXT         NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    decided_by      VARCHAR(60)  NULL,
    decision_reason VARCHAR(500) NULL,
    result          VARCHAR(500) NULL,
    created_at      DATETIME(3)  NOT NULL,
    decided_at      DATETIME(3)  NULL,
    INDEX ix_proposals_trace (trace_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin;

CREATE TABLE agent_audit (
    id         BIGINT      AUTO_INCREMENT PRIMARY KEY,
    trace_id   VARCHAR(40) NOT NULL,
    seq        INT         NOT NULL,
    kind       VARCHAR(20) NOT NULL,
    content    MEDIUMTEXT  NOT NULL,
    created_at DATETIME(3) NOT NULL,
    CONSTRAINT uk_audit_trace_seq UNIQUE (trace_id, seq)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin;
