package com.payroute.webhook;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payroute.AbstractIntegrationTest;
import com.payroute.payment.PaymentFixtures;
import com.payroute.payment.PaymentStatus;
import com.payroute.payment.TransitionReason;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Phase 8: after-commit publication, idempotent consumers, and webhook delivery. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EventsAndWebhooksTest extends AbstractIntegrationTest {

    @Autowired
    PaymentFixtures fixtures;

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    ObjectMapper json;

    @Autowired
    WebhookService webhooks;

    @Autowired
    WebhookDispatcher dispatcher;

    @Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;

    @BeforeEach
    void reset() {
        MERCHANT.reset();
    }

    @Test
    void eventNotPublishedWhenTransactionRollsBack() {
        var p = fixtures.create(1000);
        assertThatThrownBy(() -> fixtures.transitionThenRollBack(p.id(), PaymentStatus.PROCESSING,
                TransitionReason.PROCESSING_STARTED)).hasMessageContaining("on purpose");

        // Positive control: a committed transition on the same payment is published.
        fixtures.transition(p.id(), PaymentStatus.PROCESSING, TransitionReason.PROCESSING_STARTED);

        var seen = consumeFor(p.publicId(), Duration.ofSeconds(8), events -> events.size() >= 1);
        assertThat(seen).hasSize(1);
        // seq 2 is the committed PROCESSING; the rolled-back attempt never produced an event at all.
        assertThat(seen.getFirst().eventId()).isEqualTo("evt_" + p.publicId() + "_2");
        assertThat(seen.getFirst().toStatus()).isEqualTo("PROCESSING");
    }

    @Test
    void duplicateEventProcessingIsIdempotent() throws Exception {
        String bank = "HDFC";
        var event = new LifecycleEvent("evt_dup_" + UUID.randomUUID(), "pay_dup_" + shortId(), 3,
                "PROCESSING", "FAILED", "GATEWAY_DECLINED", 1000, "INR", "ord_1", "gw_a", bank, Instant.now());
        String message = json.writeValueAsString(event);
        kafka.send(KafkaTopics.LIFECYCLE, event.paymentId(), message).get();
        kafka.send(KafkaTopics.LIFECYCLE, event.paymentId(), message).get();

        // Any running instance may consume a partition (two app contexts share these consumer
        // groups in this test run, as two deployments would), so the proof is in the shared database.
        await(() -> webhooks.byEventId(event.eventId()).isPresent() && processedBy("metrics", event.eventId()) == 1);
        Thread.sleep(1500); // give the duplicate every chance to be (wrongly) applied

        assertThat(webhooks.forPayment(event.paymentId())).hasSize(1);
        assertThat(processedBy("metrics", event.eventId())).isEqualTo(1);
    }

    @Test
    void webhookRetriedWithBackoffOnServerError() {
        var event = enqueueFailedEvent();
        MERCHANT.answer((id, n) -> n == 1 ? 500 : 200);

        await(() -> {
            dispatcher.runOnce();
            return webhooks.byEventId(event.eventId()).orElseThrow().status().equals("DELIVERED");
        });

        var delivery = webhooks.byEventId(event.eventId()).orElseThrow();
        assertThat(delivery.attempts()).isEqualTo(2);
        assertThat(delivery.lastStatusCode()).isEqualTo(200);
        assertThat(MERCHANT.receivedFor(event.eventId())).hasSize(2);
    }

    @Test
    void webhookMovesToDeadLetterAfterRetryBudget() {
        var event = enqueueFailedEvent();
        MERCHANT.answer((id, n) -> 500);

        await(() -> {
            dispatcher.runOnce();
            return webhooks.byEventId(event.eventId()).orElseThrow().status().equals("DEAD_LETTER");
        });

        var delivery = webhooks.byEventId(event.eventId()).orElseThrow();
        assertThat(delivery.attempts()).isEqualTo(3); // the test retry budget
        assertThat(delivery.lastStatusCode()).isEqualTo(500);
        // No further attempts once dead-lettered.
        dispatcher.runOnce();
        assertThat(MERCHANT.receivedFor(event.eventId())).hasSize(3);
    }

    @Test
    void webhookPayloadCarriesStableEventId() throws Exception {
        var event = enqueueFailedEvent();
        MERCHANT.answer((id, n) -> n == 1 ? 503 : 200);
        await(() -> {
            dispatcher.runOnce();
            return MERCHANT.receivedFor(event.eventId()).size() == 2;
        });

        var received = MERCHANT.receivedFor(event.eventId());
        assertThat(received.get(0).body()).isEqualTo(received.get(1).body());
        for (var r : received) {
            assertThat(r.eventId()).isEqualTo(event.eventId());
            var body = json.readTree(r.body());
            assertThat(body.get("event_id").asText()).isEqualTo(event.eventId());
            assertThat(body.get("type").asText()).isEqualTo("payment.failed");
            // Signature verifies with the shared secret.
            long ts = Long.parseLong(r.signature().split(",")[0].substring(2));
            assertThat(r.signature()).isEqualTo(WebhookSigner.sign("dev-webhook-secret", ts, r.body()));
        }
    }

    private LifecycleEvent enqueueFailedEvent() {
        var event = new LifecycleEvent("evt_wh_" + UUID.randomUUID(), "pay_wh_" + shortId(), 3, "PROCESSING",
                "FAILED", "GATEWAY_DECLINED", 4250, "INR", "ord_wh", "gw_a", "HDFC", Instant.now());
        assertThat(webhooks.enqueue(event)).isTrue();
        assertThat(webhooks.enqueue(event)).isFalse(); // idempotent enqueue
        return event;
    }

    private List<LifecycleEvent> consumeFor(String publicId, Duration max,
                                            java.util.function.Predicate<List<LifecycleEvent>> enough) {
        var props = Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        var found = new ArrayList<LifecycleEvent>();
        try (var consumer = new KafkaConsumer<String, String>(props)) {
            consumer.subscribe(List.of(KafkaTopics.LIFECYCLE));
            long deadline = System.nanoTime() + max.toNanos();
            while (System.nanoTime() < deadline) {
                for (var record : consumer.poll(Duration.ofMillis(300))) {
                    if (publicId.equals(record.key())) {
                        try {
                            found.add(json.readValue(record.value(), LifecycleEvent.class));
                        } catch (Exception e) {
                            throw new IllegalStateException(e);
                        }
                    }
                }
                if (enough.test(found)) {
                    // keep polling briefly so a wrongly published extra event would also be caught
                    long grace = System.nanoTime() + Duration.ofSeconds(2).toNanos();
                    while (System.nanoTime() < grace) {
                        for (var record : consumer.poll(Duration.ofMillis(300))) {
                            if (publicId.equals(record.key())) {
                                try {
                                    found.add(json.readValue(record.value(), LifecycleEvent.class));
                                } catch (Exception e) {
                                    throw new IllegalStateException(e);
                                }
                            }
                        }
                    }
                    break;
                }
            }
        }
        return found;
    }

    private int processedBy(String consumer, String eventId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM processed_events WHERE consumer = ? AND event_id = ?",
                Integer.class, consumer, eventId);
    }

    private static String shortId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }

    private static void await(BooleanSupplier done) {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!done.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("condition not reached within 20s");
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }
}
