package com.payroute.payment;

import com.payroute.gateway.GatewayAdapter;
import com.payroute.gateway.GatewayOutcome;
import com.payroute.routing.RoutingEngine;
import com.payroute.routing.RoutingRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.Set;

/**
 * Drives one payment from CREATED to a terminal or PENDING state: route, call, record, and fail
 * over only from a definite failure.
 *
 * <p>No transaction is open while a gateway is called. The attempt row is committed before the
 * call, so a crash during the call leaves enough to resolve it later.
 */
@Service
public class PaymentProcessor {

    private static final Logger log = LoggerFactory.getLogger(PaymentProcessor.class);

    private enum Next { STOP, FAIL_OVER }

    private final PaymentTransactions tx;
    private final RoutingEngine routing;
    private final GatewayAdapter gateways;
    private final int maxAttempts;

    PaymentProcessor(PaymentTransactions tx, RoutingEngine routing, GatewayAdapter gateways,
                     @Value("${payroute.processing.max-attempts:3}") int maxAttempts) {
        this.tx = tx;
        this.routing = routing;
        this.gateways = gateways;
        this.maxAttempts = maxAttempts;
    }

    public void process(long paymentId) {
        ProcessingContext ctx;
        try {
            var started = tx.startProcessing(paymentId);
            if (started.isEmpty()) {
                return; // not CREATED any more: someone else processed it
            }
            ctx = started.get();
        } catch (OptimisticLockingFailureException lostRace) {
            return; // another instance claimed it first
        }

        Set<String> excluded = new HashSet<>();
        for (int attemptNo = 1; attemptNo <= maxAttempts; attemptNo++) {
            var decision = routing.choose(new RoutingRequest(ctx.bank(), ctx.paymentMethod(), ctx.amountBand(),
                    excluded));
            if (decision.isEmpty()) {
                OptimisticRetry.run(() -> tx.failNoGateway(paymentId, "tried " + excluded));
                return;
            }
            String gateway = decision.get().gateway();
            var ticket = tx.openAttempt(paymentId, gateway);
            var result = gateways.charge(gateway, ticket.chargeRequest());
            boolean last = attemptNo == maxAttempts;

            Next next = switch (result.outcome()) {
                case GatewayOutcome.Succeeded s -> {
                    recordSuccess(ticket, s.gatewayTxnId(), result);
                    yield Next.STOP;
                }
                case GatewayOutcome.Declined d -> {
                    boolean failOver = d.retryable() && !last;
                    OptimisticRetry.run(() -> tx.recordDecline(ticket.attemptId(), d.code(), result.elapsed(),
                            !failOver));
                    yield failOver ? Next.FAIL_OVER : Next.STOP;
                }
                case GatewayOutcome.TimedOut t -> {
                    // Rule 5: unknown means unknown. PENDING, no failover, resolved against this gateway.
                    OptimisticRetry.run(() -> tx.recordUnknown(ticket.attemptId(), AttemptStatus.TIMED_OUT,
                            "timeout", result.elapsed()));
                    yield Next.STOP;
                }
                case GatewayOutcome.Errored e when e.chargeCertainlyNotMade() -> {
                    OptimisticRetry.run(() -> tx.recordCertainError(ticket.attemptId(), e.reason(), result.elapsed(),
                            last));
                    yield last ? Next.STOP : Next.FAIL_OVER;
                }
                case GatewayOutcome.Errored e -> {
                    OptimisticRetry.run(() -> tx.recordUnknown(ticket.attemptId(), AttemptStatus.UNKNOWN, e.reason(),
                            result.elapsed()));
                    yield Next.STOP;
                }
            };
            if (next == Next.STOP) {
                return;
            }
            excluded.add(gateway);
        }
    }

    private void recordSuccess(AttemptTicket ticket, String txnId, GatewayAdapter.Result result) {
        try {
            OptimisticRetry.run(() -> tx.recordSuccess(ticket.attemptId(), txnId, result.elapsed(),
                    TransitionReason.GATEWAY_SUCCEEDED, AttemptStatus.SUCCEEDED));
        } catch (DataIntegrityViolationException duplicateTxnId) {
            // The gateway reused a transaction id. Do not book it twice: treat as unknown and resolve.
            log.error("Duplicate gateway transaction id {} on {} for attempt {}", txnId, ticket.gateway(),
                    ticket.attemptId());
            OptimisticRetry.run(() -> tx.recordUnknown(ticket.attemptId(), AttemptStatus.UNKNOWN,
                    "duplicate_gateway_txn_id", result.elapsed()));
        }
    }
}
