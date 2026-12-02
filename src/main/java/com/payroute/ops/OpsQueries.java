package com.payroute.ops;

import com.payroute.gateway.GatewayDirectory;
import com.payroute.ledger.LedgerService;
import com.payroute.payment.PaymentQueries;
import com.payroute.routing.RoutingEngine;
import com.payroute.webhook.WebhookService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Read-only queries for the operations console and the agent's tools. Every method runs in a
 * read-only transaction; nothing here can write.
 */
@Service
@Transactional(readOnly = true)
public class OpsQueries {

    public static final int MAX_PAGE_SIZE = 100;

    /** Attempt statuses that are a definite answer from the gateway. */
    private static final String DEFINITE = "('SUCCEEDED','LATE_SUCCEEDED','DUPLICATE_CHARGE','DECLINED','NOT_CHARGED')";
    private static final String CHARGED = "('SUCCEEDED','LATE_SUCCEEDED','DUPLICATE_CHARGE')";

    private final JdbcTemplate jdbc;
    private final GatewayDirectory gateways;
    private final PaymentQueries payments;
    private final LedgerService ledger;
    private final WebhookService webhooks;
    private final RoutingEngine routing;
    private final Clock clock;

    OpsQueries(JdbcTemplate jdbc, GatewayDirectory gateways, PaymentQueries payments, LedgerService ledger,
               WebhookService webhooks, RoutingEngine routing, Clock clock) {
        this.jdbc = jdbc;
        this.gateways = gateways;
        this.payments = payments;
        this.ledger = ledger;
        this.webhooks = webhooks;
        this.routing = routing;
        this.clock = clock;
    }

    public OpsViews.GatewaysResponse gateways(Duration window) {
        var since = clock.instant().minus(window);
        var ts = Timestamp.from(since);
        Map<String, long[]> counts = new HashMap<>(); // gateway -> {attempts, definite, charged}
        jdbc.query("""
                SELECT gateway, COUNT(*) AS n,
                       SUM(CASE WHEN status IN %s THEN 1 ELSE 0 END) AS definite,
                       SUM(CASE WHEN status IN %s THEN 1 ELSE 0 END) AS charged
                FROM payment_attempts
                WHERE created_at >= ? AND NOT (status = 'ERRORED' AND outcome_code = 'circuit_open')
                GROUP BY gateway
                """.formatted(DEFINITE, CHARGED), rs -> {
            counts.put(rs.getString("gateway"),
                    new long[] {rs.getLong("n"), rs.getLong("definite"), rs.getLong("charged")});
        }, ts);
        long total = counts.values().stream().mapToLong(c -> c[0]).sum();

        var rows = new ArrayList<OpsViews.GatewayRow>();
        for (String name : gateways.names()) {
            long[] c = counts.getOrDefault(name, new long[3]);
            Double rate = c[1] == 0 ? null : (double) c[2] / c[1];
            double share = total == 0 ? 0.0 : (double) c[0] / total;
            rows.add(new OpsViews.GatewayRow(name, gateways.circuitState(name), rate, share, p99(name, ts),
                    gateways.feeBps(name), c[0]));
        }
        return new OpsViews.GatewaysResponse(since, rows);
    }

    public OpsViews.TrafficResponse traffic(Duration window) {
        var now = clock.instant();
        var since = now.minus(window);
        int bucketSeconds = (int) Math.max(60, window.toSeconds() / 60);
        Map<Instant, Map<String, Long>> buckets = new TreeMap<>();
        Map<Instant, Map<String, Long>> succeeded = new TreeMap<>();
        jdbc.query("""
                SELECT gateway, FLOOR(UNIX_TIMESTAMP(created_at) / ?) * ? AS bucket, COUNT(*) AS n,
                       SUM(status IN ('SUCCEEDED', 'LATE_SUCCEEDED')) AS ok
                FROM payment_attempts
                WHERE created_at >= ? AND NOT (status = 'ERRORED' AND outcome_code = 'circuit_open')
                GROUP BY gateway, bucket
                """, rs -> {
            var bucket = Instant.ofEpochSecond(rs.getLong("bucket"));
            buckets.computeIfAbsent(bucket, b -> new LinkedHashMap<>()).put(rs.getString("gateway"), rs.getLong("n"));
            succeeded.computeIfAbsent(bucket, b -> new LinkedHashMap<>()).put(rs.getString("gateway"), rs.getLong("ok"));
        }, bucketSeconds, bucketSeconds, Timestamp.from(since));

        var points = new ArrayList<OpsViews.TrafficPoint>();
        buckets.forEach((bucket, byGateway) -> {
            long total = byGateway.values().stream().mapToLong(Long::longValue).sum();
            for (String name : gateways.names()) {
                long n = byGateway.getOrDefault(name, 0L);
                long ok = succeeded.get(bucket).getOrDefault(name, 0L);
                points.add(new OpsViews.TrafficPoint(bucket, name, n, total == 0 ? 0 : (double) n / total,
                        n == 0 ? null : (double) ok / n));
            }
        });
        var markers = gateways.circuitEventsSince(since).stream()
                .map(e -> new OpsViews.CircuitMarker(e.gateway(), e.from(), e.to(), e.at())).toList();
        return new OpsViews.TrafficResponse(since, bucketSeconds, points, markers);
    }

    public OpsViews.Page<OpsViews.PaymentRow> payments(String status, String bank, String gateway, int page,
                                                       int size) {
        int safeSize = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        int safePage = Math.max(0, page);
        var where = new StringBuilder(" WHERE 1=1");
        var args = new ArrayList<Object>();
        if (status != null && !status.isBlank()) {
            where.append(" AND p.status = ?");
            args.add(status);
        }
        if (bank != null && !bank.isBlank()) {
            where.append(" AND p.bank = ?");
            args.add(bank);
        }
        if (gateway != null && !gateway.isBlank()) {
            where.append(" AND p.gateway = ?");
            args.add(gateway);
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM payments p" + where, Long.class, args.toArray());

        var pageArgs = new ArrayList<>(args);
        pageArgs.add(safeSize);
        pageArgs.add(safePage * safeSize);
        var items = jdbc.query("""
                SELECT p.public_id, p.amount_minor, p.currency, p.status, p.gateway, p.bank, p.created_at,
                       p.updated_at, (SELECT COUNT(*) FROM payment_attempts a WHERE a.payment_id = p.id) AS attempts
                FROM payments p""" + where + " ORDER BY p.id DESC LIMIT ? OFFSET ?",
                (rs, i) -> new OpsViews.PaymentRow(rs.getString("public_id"), rs.getLong("amount_minor"),
                        rs.getString("currency"), rs.getString("status"), rs.getInt("attempts"),
                        rs.getString("gateway"), rs.getString("bank"), rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()),
                pageArgs.toArray());

        Map<String, Long> statusCounts = new TreeMap<>();
        jdbc.query("SELECT status, COUNT(*) AS n FROM payments GROUP BY status",
                rs -> {
                    statusCounts.put(rs.getString("status"), rs.getLong("n"));
                });
        return new OpsViews.Page<>(items, safePage, safeSize, total == null ? 0 : total, statusCounts);
    }

    public Optional<OpsViews.PaymentDetail> payment(String publicId) {
        return payments.timeline(publicId).map(t -> new OpsViews.PaymentDetail(t,
                ledger.entriesFor(t.payment().id()), webhooks.forPayment(publicId)));
    }

    public OpsViews.Summary summary() {
        var now = clock.instant();
        var hourAgo = Timestamp.from(now.minus(Duration.ofHours(1)));
        var dayStart = Timestamp.from(now.truncatedTo(ChronoUnit.DAYS));

        Map<String, Long> lastHour = new HashMap<>();
        jdbc.query("SELECT status, COUNT(*) AS n FROM payments WHERE created_at >= ? GROUP BY status",
                rs -> {
                    lastHour.put(rs.getString("status"), rs.getLong("n"));
                }, hourAgo);
        long succeeded = lastHour.getOrDefault("SUCCESS", 0L) + lastHour.getOrDefault("REFUNDED", 0L);
        long failed = lastHour.getOrDefault("FAILED", 0L);
        Double successRate = succeeded + failed == 0 ? null : (double) succeeded / (succeeded + failed);

        long paymentsToday = count("SELECT COUNT(*) FROM payments WHERE created_at >= ?", dayStart);
        long volumeToday = count("""
                SELECT COALESCE(SUM(amount_minor), 0) FROM payments
                WHERE created_at >= ? AND status IN ('SUCCESS', 'REFUNDED')""", dayStart);
        long pending = count("SELECT COUNT(*) FROM payments WHERE status = 'PENDING'");
        long review = count("SELECT COUNT(*) FROM payments WHERE status = 'MANUAL_REVIEW'");
        long duplicates = count("SELECT COUNT(*) FROM payment_attempts WHERE status = 'DUPLICATE_CHARGE'");

        return new OpsViews.Summary(successRate, paymentsToday, volumeToday, pending, review, duplicates,
                ledger.imbalance(), webhooks.countByStatus("DEAD_LETTER"), routing.algorithmName(),
                routing.explorationShare(), now);
    }

    /** Recent failed payments, for the agent's investigation tools. */
    public List<OpsViews.PaymentRow> recentFailures(String gateway, String bank, Duration window, int limit) {
        var args = new ArrayList<Object>();
        args.add(Timestamp.from(clock.instant().minus(window)));
        var where = new StringBuilder(" WHERE p.status IN ('FAILED','PENDING','MANUAL_REVIEW') AND p.created_at >= ?");
        if (gateway != null && !gateway.isBlank()) {
            where.append(" AND p.gateway = ?");
            args.add(gateway);
        }
        if (bank != null && !bank.isBlank()) {
            where.append(" AND p.bank = ?");
            args.add(bank);
        }
        args.add(Math.min(limit, MAX_PAGE_SIZE));
        return jdbc.query("""
                SELECT p.public_id, p.amount_minor, p.currency, p.status, p.gateway, p.bank, p.created_at,
                       p.updated_at, (SELECT COUNT(*) FROM payment_attempts a WHERE a.payment_id = p.id) AS attempts
                FROM payments p""" + where + " ORDER BY p.id DESC LIMIT ?",
                (rs, i) -> new OpsViews.PaymentRow(rs.getString("public_id"), rs.getLong("amount_minor"),
                        rs.getString("currency"), rs.getString("status"), rs.getInt("attempts"),
                        rs.getString("gateway"), rs.getString("bank"), rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()),
                args.toArray());
    }

    private Long p99(String gateway, Timestamp since) {
        List<Integer> latencies = jdbc.queryForList("""
                SELECT latency_ms FROM payment_attempts
                WHERE gateway = ? AND created_at >= ? AND latency_ms IS NOT NULL
                ORDER BY latency_ms LIMIT 20000""", Integer.class, gateway, since);
        if (latencies.isEmpty()) {
            return null;
        }
        int index = (int) Math.ceil(0.99 * latencies.size()) - 1;
        return (long) latencies.get(Math.max(0, index));
    }

    private long count(String sql, Object... args) {
        Number n = jdbc.queryForObject(sql, Number.class, args);
        return n == null ? 0 : n.longValue();
    }
}
