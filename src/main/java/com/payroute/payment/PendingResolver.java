package com.payroute.payment;

import com.payroute.gateway.GatewayAdapter;
import com.payroute.gateway.StatusOutcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Executors;

/**
 * Resolves PENDING payments by asking the gateway what happened to the attempt's reference.
 * Safe to run on several instances at once: rows are claimed with SKIP LOCKED and a lease, and
 * every resulting transition is version-checked.
 */
@Service
@EnableConfigurationProperties(ResolverProperties.class)
public class PendingResolver {

    private static final Logger log = LoggerFactory.getLogger(PendingResolver.class);

    private final PaymentTransactions tx;
    private final GatewayAdapter gateways;
    private final ResolverProperties props;
    private final Clock clock;

    PendingResolver(PaymentTransactions tx, GatewayAdapter gateways, ResolverProperties props, Clock clock) {
        this.tx = tx;
        this.gateways = gateways;
        this.props = props;
        this.clock = clock;
    }

    /** One sweep. Returns how many payments were examined. */
    public int runOnce() {
        var ids = tx.claimDue(props.batchSize(), props.lease());
        if (ids.isEmpty()) {
            return 0;
        }
        // Each poll may wait up to a read timeout; virtual threads make waiting in parallel cheap.
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (long id : ids) {
                pool.submit(() -> resolveOne(id));
            }
        }
        return ids.size();
    }

    void resolveOne(long paymentId) {
        try {
            var maybeTarget = tx.pollTarget(paymentId);
            if (maybeTarget.isEmpty()) {
                return;
            }
            var target = maybeTarget.get();
            var status = gateways.status(target.gateway(), target.reference());
            switch (status) {
                case StatusOutcome.Charged c -> OptimisticRetry.run(() -> tx.recordSuccess(target.attemptId(),
                        c.gatewayTxnId(), null, TransitionReason.RESOLVED_SUCCEEDED, AttemptStatus.SUCCEEDED));
                case StatusOutcome.NotCharged n -> OptimisticRetry.run(() ->
                        tx.resolveNotCharged(target.attemptId(), n.code()));
                case StatusOutcome.NotFound nf -> {
                    var age = Duration.between(target.attemptCreatedAt(), clock.instant());
                    if (age.compareTo(props.notFoundGrace()) > 0) {
                        OptimisticRetry.run(() -> tx.resolveNotCharged(target.attemptId(), "not_found_at_gateway"));
                    } else {
                        reschedule(paymentId);
                    }
                }
                case StatusOutcome.Unavailable u -> reschedule(paymentId);
            }
        } catch (DataIntegrityViolationException | IllegalStateException e) {
            log.error("Could not resolve payment {}: {}", paymentId, e.getMessage());
            reschedule(paymentId);
        } catch (RuntimeException e) {
            log.warn("Resolution of payment {} failed, will retry: {}", paymentId, e.getMessage());
            reschedule(paymentId);
        }
    }

    private void reschedule(long paymentId) {
        OptimisticRetry.run(() -> tx.reschedulePoll(paymentId, props.pollBudget(), props.backoffBase(),
                props.backoffMax()));
    }
}
