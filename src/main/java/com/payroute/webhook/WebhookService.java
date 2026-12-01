package com.payroute.webhook;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Persistence for webhook deliveries. The payload is built once and stored, so every retry is identical. */
@Service
public class WebhookService {

    static final String PENDING = "PENDING";
    static final String DELIVERED = "DELIVERED";
    static final String DEAD_LETTER = "DEAD_LETTER";

    private static final RowMapper<WebhookDelivery> ROW = (rs, i) -> new WebhookDelivery(
            rs.getLong("id"), rs.getString("event_id"), rs.getString("payment_public_id"),
            rs.getString("event_type"), rs.getString("payload"), rs.getString("status"), rs.getInt("attempts"),
            rs.getTimestamp("next_attempt_at").toInstant(),
            (Integer) rs.getObject("last_status_code"), rs.getString("last_error"));

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Clock clock;

    WebhookService(JdbcTemplate jdbc, ObjectMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    /** Idempotent: the unique event id makes a redelivered event a no-op. */
    public boolean enqueue(LifecycleEvent event) {
        String type = event.webhookType();
        if (type == null) {
            return false;
        }
        var now = Timestamp.from(clock.instant());
        try {
            jdbc.update("""
                    INSERT INTO webhook_deliveries
                      (event_id, payment_public_id, event_type, payload, status, attempts, next_attempt_at,
                       created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'PENDING', 0, ?, ?, ?)
                    """, event.eventId(), event.paymentId(), type, payload(event, type), now, now, now);
            return true;
        } catch (DuplicateKeyException alreadyQueued) {
            return false;
        }
    }

    /** Claims due deliveries for this dispatcher (SKIP LOCKED + lease), like the pending resolver. */
    @Transactional
    public List<WebhookDelivery> claimDue(int batch, Instant leaseUntil) {
        var now = Timestamp.from(clock.instant());
        var due = jdbc.query("""
                SELECT * FROM webhook_deliveries
                WHERE status = 'PENDING' AND next_attempt_at <= ?
                ORDER BY next_attempt_at LIMIT ? FOR UPDATE SKIP LOCKED
                """, ROW, now, batch);
        for (var d : due) {
            jdbc.update("UPDATE webhook_deliveries SET next_attempt_at = ? WHERE id = ?",
                    Timestamp.from(leaseUntil), d.id());
        }
        return due;
    }

    void markDelivered(long id, int statusCode) {
        jdbc.update("""
                UPDATE webhook_deliveries SET status = 'DELIVERED', attempts = attempts + 1, last_status_code = ?,
                  last_error = NULL, updated_at = ? WHERE id = ?
                """, statusCode, Timestamp.from(clock.instant()), id);
    }

    void markFailed(long id, Integer statusCode, String error, Instant nextAttempt, boolean deadLetter) {
        jdbc.update("""
                UPDATE webhook_deliveries SET status = ?, attempts = attempts + 1, last_status_code = ?,
                  last_error = ?, next_attempt_at = ?, updated_at = ? WHERE id = ?
                """, deadLetter ? DEAD_LETTER : PENDING, statusCode, truncate(error), Timestamp.from(nextAttempt),
                Timestamp.from(clock.instant()), id);
    }

    public Optional<WebhookDelivery> byEventId(String eventId) {
        return jdbc.query("SELECT * FROM webhook_deliveries WHERE event_id = ?", ROW, eventId).stream().findFirst();
    }

    public List<WebhookDelivery> forPayment(String publicId) {
        return jdbc.query("SELECT * FROM webhook_deliveries WHERE payment_public_id = ? ORDER BY id", ROW, publicId);
    }

    public long countByStatus(String status) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM webhook_deliveries WHERE status = ?", Long.class, status);
        return n == null ? 0 : n;
    }

    private String payload(LifecycleEvent event, String type) {
        var data = new LinkedHashMap<String, Object>();
        data.put("payment_id", event.paymentId());
        data.put("status", event.toStatus());
        data.put("amount_minor", event.amountMinor());
        data.put("currency", event.currency());
        data.put("order_id", event.orderId());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("event_id", event.eventId());
        body.put("type", type);
        body.put("created_at", event.occurredAt().toString());
        body.put("data", data);
        try {
            return json.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String truncate(String s) {
        return s == null ? null : s.substring(0, Math.min(255, s.length()));
    }
}
