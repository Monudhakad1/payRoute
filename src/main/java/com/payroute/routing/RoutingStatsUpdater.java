package com.payroute.routing;

import com.payroute.payment.AttemptResolved;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Updates statistics after the attempt's transaction commits, on another thread. Never on the
 * request path; a Redis failure here loses one data point, not a payment.
 */
@Component
class RoutingStatsUpdater {

    private static final Logger log = LoggerFactory.getLogger(RoutingStatsUpdater.class);

    private final StatsStore stats;

    RoutingStatsUpdater(StatsStore stats) {
        this.stats = stats;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(AttemptResolved event) {
        try {
            stats.record(Segment.leaf(event.gateway(), event.bank(), event.paymentMethod(), event.amountBand()),
                    event.success(), event.occurredAt());
        } catch (RuntimeException e) {
            log.warn("Could not record routing statistics for {}: {}", event.gateway(), e.getMessage());
        }
    }
}
