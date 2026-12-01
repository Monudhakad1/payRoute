package com.payroute.webhook;

import java.time.Instant;

/** A row of webhook_deliveries, as the dispatcher and ops API see it. */
public record WebhookDelivery(long id, String eventId, String paymentPublicId, String eventType, String payload,
                              String status, int attempts, Instant nextAttemptAt, Integer lastStatusCode,
                              String lastError) {
}
