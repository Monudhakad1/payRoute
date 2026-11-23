package com.payroute.payment;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

/** Test helper living in the payment package so it can reach package-private state. */
@Component
public class PaymentFixtures {

    private final PaymentService service;
    private final PaymentRepository payments;
    private final PaymentStateMachine stateMachine;
    private final TransactionTemplate tx;

    PaymentFixtures(PaymentService service, PaymentRepository payments, PaymentStateMachine stateMachine,
                    TransactionTemplate tx) {
        this.service = service;
        this.payments = payments;
        this.stateMachine = stateMachine;
        this.tx = tx;
    }

    public PaymentView create(long amountMinor) {
        return create(amountMinor, "HDFC");
    }

    public PaymentView create(long amountMinor, String bank) {
        return service.createPayment("test-" + UUID.randomUUID(),
                new NewPayment(amountMinor, "INR", "ord_" + UUID.randomUUID(), "card", bank)).payment();
    }

    /** Applies a transition in its own transaction, through the one real code path. */
    public void transition(long paymentId, PaymentStatus to, TransitionReason reason) {
        tx.executeWithoutResult(s -> stateMachine.transitionTo(payments.findById(paymentId).orElseThrow(), to, reason));
    }

    /** Applies a transition, then fails the transaction: everything it did must disappear. */
    public void transitionThenRollBack(long paymentId, PaymentStatus to, TransitionReason reason) {
        tx.executeWithoutResult(s -> {
            stateMachine.transitionTo(payments.findById(paymentId).orElseThrow(), to, reason);
            throw new IllegalStateException("rolled back on purpose");
        });
    }

    public PaymentStatus status(long paymentId) {
        return payments.findById(paymentId).orElseThrow().getStatus();
    }

    public PaymentView view(long paymentId) {
        return payments.findById(paymentId).orElseThrow().toView();
    }
}
