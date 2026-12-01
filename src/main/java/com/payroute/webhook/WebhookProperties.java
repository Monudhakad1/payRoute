package com.payroute.webhook;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;
import java.time.Duration;

@ConfigurationProperties("payroute.webhook")
public record WebhookProperties(
        URI merchantUrl,
        String secret,
        @DefaultValue("8") int retryBudget,
        @DefaultValue("2s") Duration backoffBase,
        @DefaultValue("1h") Duration backoffMax,
        @DefaultValue("2s") Duration connectTimeout,
        @DefaultValue("5s") Duration readTimeout,
        @DefaultValue("50") int batchSize) {
}
