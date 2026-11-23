package com.payroute.payment;

import com.payroute.common.PublicIds;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;

/**
 * The transactional insert, in its own bean so that {@link PaymentService} calls it through the
 * Spring proxy. A duplicate key surfaces as DataIntegrityViolationException after this
 * transaction has rolled back, leaving the caller free to read the winning row in a fresh one.
 */
@Component
class PaymentCreator {

    private final PaymentRepository payments;
    private final PaymentStateMachine stateMachine;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    PaymentCreator(PaymentRepository payments, PaymentStateMachine stateMachine,
                   ApplicationEventPublisher events, Clock clock) {
        this.payments = payments;
        this.stateMachine = stateMachine;
        this.events = events;
        this.clock = clock;
    }

    @Transactional
    public Payment insert(String idempotencyKey, String requestHash, NewPayment request) {
        var payment = new Payment(PublicIds.newId("pay"), request.amountMinor(), request.currency(),
                request.orderId(), request.paymentMethod(), request.bank(), idempotencyKey, requestHash,
                clock.instant());
        payments.saveAndFlush(payment);
        stateMachine.recordCreation(payment);
        events.publishEvent(new PaymentCreated(payment.getId(), payment.getPublicId()));
        return payment;
    }
}
