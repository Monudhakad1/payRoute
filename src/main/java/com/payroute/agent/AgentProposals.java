package com.payroute.agent;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Proposals and their decisions. A proposal is a row; approving it is a conditional update
 * (PROPOSED → APPROVED) so a double click, a retry or two operators racing execute it at most once.
 * Rejection needs a reason. Both decisions are written to the audit log under the proposal's
 * trace id.
 */
@Component
public class AgentProposals implements ProposalSink {

    public enum Status { PROPOSED, APPROVED, EXECUTED, EXECUTION_FAILED, REJECTED }

    public record Proposal(long id, String traceId, ProposalAction action, String target, String rationale,
                           Status status, String decidedBy, String decisionReason, String result, Instant createdAt,
                           Instant decidedAt) {
    }

    public static class NotPendingException extends RuntimeException {
        public NotPendingException(long id, Status status) {
            super("proposal " + id + " is " + status + ", not PROPOSED");
        }
    }

    public static class NotFoundException extends RuntimeException {
        public NotFoundException(long id) {
            super("no proposal " + id);
        }
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final AuditSink audit;
    private final ProposalExecutor executor;

    public AgentProposals(JdbcTemplate jdbc, Clock clock, AuditSink audit, ProposalExecutor executor) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.audit = audit;
        this.executor = executor;
    }

    @Override
    public long propose(String traceId, ProposalAction action, String target, String rationale) {
        var keys = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.update(con -> {
            var ps = con.prepareStatement("""
                    INSERT INTO agent_proposals (trace_id, action, target, rationale, status, created_at)
                    VALUES (?, ?, ?, ?, 'PROPOSED', ?)""", java.sql.Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, traceId);
            ps.setString(2, action.name());
            ps.setString(3, target);
            ps.setString(4, rationale);
            ps.setTimestamp(5, Timestamp.from(clock.instant()));
            return ps;
        }, keys);
        long id = keys.getKey().longValue();
        audit.append(traceId, AuditSink.Kind.PROPOSAL, "#" + id + " " + action + " " + target + ": " + rationale);
        return id;
    }

    /** Executes the proposal through deterministic code, once. */
    public Proposal approve(long id, String operator) {
        var proposal = find(id).orElseThrow(() -> new NotFoundException(id));
        int claimed = jdbc.update("""
                UPDATE agent_proposals SET status = 'APPROVED', decided_by = ?, decided_at = ?
                WHERE id = ? AND status = 'PROPOSED'""", operator, Timestamp.from(clock.instant()), id);
        if (claimed == 0) {
            throw new NotPendingException(id, find(id).orElseThrow().status());
        }
        audit.append(proposal.traceId(), AuditSink.Kind.DECISION, "#" + id + " APPROVED by " + operator);
        Status status;
        String result;
        try {
            result = executor.execute(proposal.action(), proposal.target());
            status = Status.EXECUTED;
        } catch (RuntimeException e) {
            result = "not executed: " + e.getMessage();
            status = Status.EXECUTION_FAILED;
        }
        String stored = result.length() > 500 ? result.substring(0, 500) : result;
        jdbc.update("UPDATE agent_proposals SET status = ?, result = ? WHERE id = ?", status.name(), stored, id);
        audit.append(proposal.traceId(), AuditSink.Kind.EXECUTION, "#" + id + " " + status + ": " + stored);
        return find(id).orElseThrow();
    }

    public Proposal reject(long id, String operator, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("a rejection needs a reason");
        }
        var proposal = find(id).orElseThrow(() -> new NotFoundException(id));
        int updated = jdbc.update("""
                UPDATE agent_proposals SET status = 'REJECTED', decided_by = ?, decision_reason = ?, decided_at = ?
                WHERE id = ? AND status = 'PROPOSED'""", operator, reason.length() > 500 ? reason.substring(0, 500)
                : reason, Timestamp.from(clock.instant()), id);
        if (updated == 0) {
            throw new NotPendingException(id, find(id).orElseThrow().status());
        }
        audit.append(proposal.traceId(), AuditSink.Kind.DECISION, "#" + id + " REJECTED by " + operator + ": " + reason);
        return find(id).orElseThrow();
    }

    public Optional<Proposal> find(long id) {
        return jdbc.query("SELECT * FROM agent_proposals WHERE id = ?", (rs, i) -> map(rs), id).stream().findFirst();
    }

    public List<Proposal> forTrace(String traceId) {
        return jdbc.query("SELECT * FROM agent_proposals WHERE trace_id = ? ORDER BY id", (rs, i) -> map(rs), traceId);
    }

    public List<Proposal> recent(int limit) {
        return jdbc.query("SELECT * FROM agent_proposals ORDER BY id DESC LIMIT ?", (rs, i) -> map(rs),
                Math.min(Math.max(limit, 1), 100));
    }

    private static Proposal map(java.sql.ResultSet rs) throws java.sql.SQLException {
        var decided = rs.getTimestamp("decided_at");
        return new Proposal(rs.getLong("id"), rs.getString("trace_id"), ProposalAction.valueOf(rs.getString("action")),
                rs.getString("target"), rs.getString("rationale"), Status.valueOf(rs.getString("status")),
                rs.getString("decided_by"), rs.getString("decision_reason"), rs.getString("result"),
                rs.getTimestamp("created_at").toInstant(), decided == null ? null : decided.toInstant());
    }
}
