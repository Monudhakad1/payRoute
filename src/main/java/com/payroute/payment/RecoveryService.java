package com.payroute.payment;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Clock;

/**
 * Finds payments abandoned by a crash: CREATED but never started (the after-commit trigger was
 * lost), or PROCESSING far longer than any call can take (the process died mid-call).
 */
@Service
public class RecoveryService {

    private final PaymentRepository payments;
    private final PaymentTransactions tx;
    private final PaymentProcessor processor;
    private final ResolverProperties props;
    private final Clock clock;

    RecoveryService(PaymentRepository payments, PaymentTransactions tx, PaymentProcessor processor,
                    ResolverProperties props, Clock clock) {
        this.payments = payments;
        this.tx = tx;
        this.processor = processor;
        this.props = props;
        this.clock = clock;
    }

    public void runOnce() {
        var now = clock.instant();
        for (long id : payments.findStuck(PaymentStatus.CREATED, now.minus(props.stuckCreatedAfter()),
                PageRequest.of(0, props.batchSize()))) {
            processor.process(id);
        }
        var cutoff = now.minus(props.stuckProcessingAfter());
        for (long id : payments.findStuck(PaymentStatus.PROCESSING, cutoff, PageRequest.of(0, props.batchSize()))) {
            try {
                OptimisticRetry.run(() -> tx.recoverStuckProcessing(id, cutoff));
            } catch (RuntimeException ignored) {
                // A live processor finished it in the meantime; nothing to recover.
            }
        }
    }
}
