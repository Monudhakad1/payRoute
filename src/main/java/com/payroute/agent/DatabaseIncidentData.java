package com.payroute.agent;

import com.payroute.ops.OpsQueries;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;

/**
 * {@link IncidentData} over the live database. Read-only transactions: the connection is put in
 * read-only mode and MySQL refuses any write on it, whatever code runs inside.
 */
@Component
@Transactional(readOnly = true)
public class DatabaseIncidentData implements IncidentData {

    static final Duration MAX_WINDOW = Duration.ofHours(24);
    static final int MAX_ROWS = 50;

    private final OpsQueries ops;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public DatabaseIncidentData(OpsQueries ops, JdbcTemplate jdbc, Clock clock) {
        this.ops = ops;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public List<String> gateways() {
        return ops.gateways(Duration.ofMinutes(1)).gateways().stream().map(g -> g.name()).toList();
    }

    @Override
    public AgentViews.GatewayMetrics gatewayMetrics(String gateway, String window) {
        Duration d = parseWindow(window);
        var since = Timestamp.from(clock.instant().minus(d));
        var counts = new TreeMap<String, Long>();
        jdbc.query("SELECT status, COUNT(*) n FROM payment_attempts WHERE gateway = ? AND created_at >= ? GROUP BY status",
                rs -> {
                    counts.put(rs.getString("status"), rs.getLong("n"));
                }, gateway, since);
        long total = counts.values().stream().mapToLong(Long::longValue).sum();
        long ok = counts.getOrDefault("SUCCEEDED", 0L) + counts.getOrDefault("LATE_SUCCEEDED", 0L);
        long timeouts = counts.getOrDefault("TIMED_OUT", 0L) + counts.getOrDefault("UNKNOWN", 0L);
        long declines = counts.getOrDefault("DECLINED", 0L);
        long errors = counts.getOrDefault("ERRORED", 0L) + counts.getOrDefault("NOT_CHARGED", 0L);

        var codes = new LinkedHashMap<String, Long>();
        jdbc.query("""
                SELECT outcome_code, COUNT(*) n FROM payment_attempts
                WHERE gateway = ? AND created_at >= ? AND outcome_code IS NOT NULL
                GROUP BY outcome_code ORDER BY n DESC LIMIT 5""",
                rs -> {
                    codes.put(rs.getString("outcome_code"), rs.getLong("n"));
                }, gateway, since);

        var byBank = new TreeMap<String, Double>();
        jdbc.query("""
                SELECT p.bank, SUM(a.status IN ('SUCCEEDED','LATE_SUCCEEDED')) ok, COUNT(*) n
                FROM payment_attempts a JOIN payments p ON p.id = a.payment_id
                WHERE a.gateway = ? AND a.created_at >= ? GROUP BY p.bank""",
                rs -> {
                    byBank.put(rs.getString("bank"), round(rs.getDouble("ok") / rs.getLong("n")));
                }, gateway, since);

        var latencies = jdbc.queryForList("""
                SELECT latency_ms FROM payment_attempts
                WHERE gateway = ? AND created_at >= ? AND latency_ms IS NOT NULL ORDER BY latency_ms""",
                Integer.class, gateway, since);
        Long p99 = latencies.isEmpty() ? null
                : (long) latencies.get(Math.min(latencies.size() - 1, (int) Math.ceil(0.99 * latencies.size()) - 1));

        String state = ops.gateways(Duration.ofMinutes(1)).gateways().stream()
                .filter(g -> g.name().equals(gateway)).map(g -> g.circuitState()).findFirst().orElse("UNKNOWN_GATEWAY");
        return new AgentViews.GatewayMetrics(gateway, window, total, rate(ok, total), rate(timeouts, total),
                rate(declines, total), rate(errors, total), p99, state, codes, byBank);
    }

    @Override
    public List<AgentViews.FailedPayment> failedPayments(AgentViews.FailedPaymentFilter f) {
        var sql = new StringBuilder("""
                SELECT p.public_id, p.status, p.gateway, p.bank, p.amount_minor, p.updated_at,
                       (SELECT a.outcome_code FROM payment_attempts a WHERE a.payment_id = p.id
                        ORDER BY a.attempt_no DESC LIMIT 1) AS outcome_code
                FROM payments p WHERE p.updated_at >= ?""");
        var args = new ArrayList<Object>();
        args.add(Timestamp.from(clock.instant().minus(Duration.ofMinutes(Math.min(f.sinceMinutes(), 1440)))));
        if (f.status() != null) {
            sql.append(" AND p.status = ?");
            args.add(f.status());
        } else {
            sql.append(" AND p.status IN ('FAILED','PENDING','MANUAL_REVIEW')");
        }
        if (f.gateway() != null) {
            sql.append(" AND p.gateway = ?");
            args.add(f.gateway());
        }
        if (f.bank() != null) {
            sql.append(" AND p.bank = ?");
            args.add(f.bank());
        }
        sql.append(" ORDER BY p.updated_at DESC LIMIT ?");
        args.add(Math.min(Math.max(f.limit(), 1), MAX_ROWS));
        return jdbc.query(sql.toString(), (rs, i) -> new AgentViews.FailedPayment(rs.getString("public_id"),
                rs.getString("status"), rs.getString("gateway"), rs.getString("bank"), rs.getString("outcome_code"),
                rs.getLong("amount_minor"), rs.getTimestamp("updated_at").toInstant()), args.toArray());
    }

    @Override
    public Optional<AgentViews.Timeline> paymentTimeline(String paymentId) {
        return ops.payment(paymentId).map(d -> new AgentViews.Timeline(d.timeline()));
    }

    @Override
    public List<AgentViews.BreakerStatus> circuitBreakers() {
        var transitions = ops.traffic(Duration.ofHours(1)).circuitEvents();
        return ops.gateways(Duration.ofMinutes(1)).gateways().stream()
                .map(g -> new AgentViews.BreakerStatus(g.name(), g.circuitState(), transitions.stream()
                        .filter(t -> t.gateway().equals(g.name()))
                        .map(t -> t.from() + "->" + t.to() + " at " + t.at()).toList()))
                .toList();
    }

    @Override
    public List<AgentViews.LedgerLine> ledgerEntries(String paymentId) {
        return ops.payment(paymentId).map(d -> d.ledgerEntries().stream()
                .map(e -> new AgentViews.LedgerLine(e.entryType().name(), e.account(), e.debitMinor(), e.creditMinor(),
                        e.createdAt()))
                .toList()).orElse(List.of());
    }

    static Duration parseWindow(String window) {
        if (window == null || !window.matches("\\d{1,4}[mh]")) {
            throw new IllegalArgumentException("window must look like 15m or 2h");
        }
        long n = Long.parseLong(window.substring(0, window.length() - 1));
        var d = window.endsWith("h") ? Duration.ofHours(n) : Duration.ofMinutes(n);
        return d.compareTo(MAX_WINDOW) > 0 ? MAX_WINDOW : d;
    }

    private static Double rate(long n, long total) {
        return total == 0 ? null : round((double) n / total);
    }

    private static double round(double v) {
        return Math.round(v * 10_000) / 10_000.0;
    }
}
