package com.payroute.webhook;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payroute.ledger.LedgerService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * The three consumers of payment lifecycle events, each in its own consumer group and each
 * idempotent. Offsets are committed by the listener container after the method returns
 * (ack-mode RECORD), never before; a crash mid-record redelivers it, and redelivery changes
 * nothing.
 *
 * <p>There is no ledger-writing consumer: rule 3 requires the ledger write in the same
 * transaction as the terminal state, so the ledger consumer here only audits.
 */
@Component
class LifecycleConsumers {

    private static final Logger log = LoggerFactory.getLogger(LifecycleConsumers.class);

    private final ObjectMapper json;
    private final WebhookService webhooks;
    private final ProcessedEvents processed;
    private final LedgerService ledger;
    private final MeterRegistry meters;
    private final Counter auditViolations;

    LifecycleConsumers(ObjectMapper json, WebhookService webhooks, ProcessedEvents processed, LedgerService ledger,
                       MeterRegistry meters) {
        this.json = json;
        this.webhooks = webhooks;
        this.processed = processed;
        this.ledger = ledger;
        this.meters = meters;
        this.auditViolations = Counter.builder("payroute.ledger.audit.violations")
                .description("SUCCESS events whose payment lacks a balanced settlement")
                .register(meters);
    }

    /** Webhook enqueue: idempotent through the unique event id on webhook_deliveries. */
    @KafkaListener(topics = KafkaTopics.LIFECYCLE, groupId = "payroute-webhooks")
    void webhooks(String message) throws Exception {
        webhooks.enqueue(json.readValue(message, LifecycleEvent.class));
    }

    /** Outcome counters by gateway and bank: deduplicated, so a redelivery never double-counts. */
    @KafkaListener(topics = KafkaTopics.LIFECYCLE, groupId = "payroute-metrics")
    void metrics(String message) throws Exception {
        var event = json.readValue(message, LifecycleEvent.class);
        if (!processed.markFirstSeen("metrics", event.eventId())) {
            return;
        }
        meters.counter("payroute.payments.outcomes", "status", event.toStatus(),
                "gateway", String.valueOf(event.gateway()), "bank", String.valueOf(event.bank())).increment();
    }

    /** Audits that every SUCCESS carries a balanced settlement. Read-only. */
    @KafkaListener(topics = KafkaTopics.LIFECYCLE, groupId = "payroute-ledger-audit")
    void ledgerAudit(String message) throws Exception {
        var event = json.readValue(message, LifecycleEvent.class);
        if (!"SUCCESS".equals(event.toStatus()) || !processed.markFirstSeen("ledger-audit", event.eventId())) {
            return;
        }
        // Event carries the public id; the ledger is keyed by internal id, looked up via the payment row.
        var entries = ledger.entriesForPublicId(event.paymentId());
        if (entries.isEmpty() || LedgerService.balance(entries) != 0) {
            auditViolations.increment();
            log.error("Ledger audit: payment {} is SUCCESS with entries {}", event.paymentId(), entries);
        }
    }
}
