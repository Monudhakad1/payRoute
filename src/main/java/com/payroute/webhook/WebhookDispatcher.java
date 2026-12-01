package com.payroute.webhook;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.Executors;

/**
 * Delivers webhooks with exponential backoff and a bounded retry budget; exhausted deliveries go
 * to the dead-letter state, visible to operations. Every attempt sends the same stored payload
 * and the same event id, so a merchant that receives one twice can tell.
 */
@Service
@EnableConfigurationProperties(WebhookProperties.class)
public class WebhookDispatcher {

    private static final Logger log = LoggerFactory.getLogger(WebhookDispatcher.class);

    private final WebhookService deliveries;
    private final WebhookProperties props;
    private final Clock clock;
    private final RestClient http;

    WebhookDispatcher(WebhookService deliveries, WebhookProperties props, Clock clock, MeterRegistry meters) {
        this.deliveries = deliveries;
        this.props = props;
        this.clock = clock;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(props.connectTimeout()).version(HttpClient.Version.HTTP_1_1).build());
        factory.setReadTimeout(props.readTimeout());
        this.http = RestClient.builder().requestFactory(factory).build();
        Gauge.builder("payroute.webhook.dlq.depth", deliveries, d -> d.countByStatus(WebhookService.DEAD_LETTER))
                .description("Webhook deliveries that exhausted their retry budget")
                .register(meters);
    }

    public int runOnce() {
        if (props.merchantUrl() == null) {
            return 0;
        }
        var lease = clock.instant().plus(props.readTimeout().multipliedBy(3));
        var due = deliveries.claimDue(props.batchSize(), lease);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (var delivery : due) {
                pool.submit(() -> deliver(delivery));
            }
        }
        return due.size();
    }

    void deliver(WebhookDelivery d) {
        long ts = clock.instant().getEpochSecond();
        try {
            var response = http.post().uri(props.merchantUrl())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-PayRoute-Event-Id", d.eventId())
                    .header("X-PayRoute-Event-Type", d.eventType())
                    .header("X-PayRoute-Signature", WebhookSigner.sign(props.secret(), ts, d.payload()))
                    .body(d.payload())
                    .retrieve()
                    .toBodilessEntity();
            deliveries.markDelivered(d.id(), response.getStatusCode().value());
        } catch (RestClientResponseException e) {
            failed(d, e.getStatusCode().value(), "HTTP " + e.getStatusCode().value());
        } catch (RuntimeException e) {
            failed(d, null, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private void failed(WebhookDelivery d, Integer status, String error) {
        int attemptsSoFar = d.attempts() + 1;
        boolean dead = attemptsSoFar >= props.retryBudget();
        long delayMs = Math.min(props.backoffMax().toMillis(),
                props.backoffBase().toMillis() * (1L << Math.min(attemptsSoFar - 1, 20)));
        Instant next = clock.instant().plusMillis(delayMs);
        deliveries.markFailed(d.id(), status, error, next, dead);
        if (dead) {
            log.warn("Webhook {} moved to dead letter after {} attempts: {}", d.eventId(), attemptsSoFar, error);
        }
    }
}
