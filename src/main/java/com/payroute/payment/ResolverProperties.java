package com.payroute.payment;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties("payroute.resolver")
public record ResolverProperties(
        @DefaultValue("8") int pollBudget,
        @DefaultValue("2s") Duration backoffBase,
        @DefaultValue("5m") Duration backoffMax,
        @DefaultValue("30s") Duration lease,
        @DefaultValue("50") int batchSize,
        @DefaultValue("30s") Duration notFoundGrace,
        @DefaultValue("30s") Duration stuckCreatedAfter,
        @DefaultValue("60s") Duration stuckProcessingAfter) {
}
