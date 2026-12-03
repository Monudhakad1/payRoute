package com.payroute.agent;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

/** {@link AuditSink} in the agent_audit table. Sequence numbers are contiguous per trace id. */
@Component
public class AuditLog implements AuditSink {

    public record Entry(String traceId, int seq, String kind, String content, Instant at) {
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public AuditLog(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public void append(String traceId, Kind kind, String content) {
        for (int attempt = 0; ; attempt++) {
            try {
                jdbc.update("""
                        INSERT INTO agent_audit (trace_id, seq, kind, content, created_at)
                        SELECT ?, COALESCE(MAX(seq), 0) + 1, ?, ?, ? FROM agent_audit WHERE trace_id = ?""",
                        traceId, kind.name(), content, Timestamp.from(clock.instant()), traceId);
                return;
            } catch (DuplicateKeyException e) {
                // Two writers took the same next seq (an approval racing the investigation); retry.
                if (attempt >= 4) {
                    throw e;
                }
            }
        }
    }

    public List<Entry> forTrace(String traceId) {
        return jdbc.query("SELECT trace_id, seq, kind, content, created_at FROM agent_audit WHERE trace_id = ? ORDER BY seq",
                (rs, i) -> new Entry(rs.getString(1), rs.getInt(2), rs.getString(3), rs.getString(4),
                        rs.getTimestamp(5).toInstant()), traceId);
    }
}
