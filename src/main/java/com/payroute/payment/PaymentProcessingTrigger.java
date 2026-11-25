package com.payroute.payment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Starts processing once the payment row has committed, on a separate (virtual) thread, so the
 * merchant's create call returns immediately. If this trigger is lost in a crash,
 * {@link RecoveryService} picks the payment up.
 */
@Component
class PaymentProcessingTrigger {

    private final PaymentProcessor processor;
    private final boolean autoStart;

    PaymentProcessingTrigger(PaymentProcessor processor,
                             @Value("${payroute.processing.auto-start:true}") boolean autoStart) {
        this.processor = processor;
        this.autoStart = autoStart;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(PaymentCreated event) {
        if (autoStart) {
            processor.process(event.paymentId());
        }
    }
}
