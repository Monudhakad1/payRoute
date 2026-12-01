package com.payroute.webhook;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payroute.payment.PaymentStatusChanged;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Publishes a transition to Kafka only after its transaction commits. A transition that rolls
 * back is never published, so consumers never see a status that did not happen.
 *
 * <p>Known gap: a crash between commit and send loses the event. Merchants are protected by the
 * ability to GET the payment; closing the gap needs a transactional outbox (see README, "Roadmap").
 */
@Component
class LifecyclePublisher {

    private static final Logger log = LoggerFactory.getLogger(LifecyclePublisher.class);

    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;

    LifecyclePublisher(KafkaTemplate<String, String> kafka, ObjectMapper json) {
        this.kafka = kafka;
        this.json = json;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(PaymentStatusChanged change) {
        var event = LifecycleEvent.from(change);
        try {
            kafka.send(KafkaTopics.LIFECYCLE, event.paymentId(), json.writeValueAsString(event))
                    .whenComplete((ok, error) -> {
                        if (error != null) {
                            log.error("Lifecycle event {} not published: {}", event.eventId(), error.getMessage());
                        }
                    });
        } catch (JsonProcessingException | RuntimeException e) {
            log.error("Lifecycle event {} not published: {}", event.eventId(), e.getMessage());
        }
    }
}
