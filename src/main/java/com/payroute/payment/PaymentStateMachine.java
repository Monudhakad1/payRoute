package com.payroute.payment;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

/**
 * The only place a payment's status changes.
 *
 * <p>Concurrency is enforced by the {@code @Version} column: two transactions that loaded the
 * same version both try to flush, and the second fails with an optimistic-lock exception. No
 * application lock is involved, so this holds across instances.
 */
@Component
public class PaymentStateMachine {

    private final PaymentRepository payments;
    private final PaymentTransitionRepository transitions;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    PaymentStateMachine(PaymentRepository payments, PaymentTransitionRepository transitions,
                        ApplicationEventPublisher events, Clock clock) {
        this.payments = payments;
        this.transitions = transitions;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Validates and applies a transition, records it in the timeline and publishes
     * {@link PaymentStatusChanged}. Requires an existing transaction: the caller owns the
     * boundary, so the ledger write for a terminal state can share it (rule 3).
     *
     * @throws IllegalTransitionException if the transition is not allowed; status is unchanged
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentStatusChanged transitionTo(Payment payment, PaymentStatus next, TransitionReason reason) {
        return transitionTo(payment, next, reason, null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentStatusChanged transitionTo(Payment payment, PaymentStatus next, TransitionReason reason,
                                             String detail) {
        var from = payment.getStatus();
        validate(from, next, reason);

        Instant now = clock.instant();
        payment.setStatus(next, now);
        // Flush now so a version conflict surfaces here, before the timeline row is written.
        payments.saveAndFlush(payment);

        int seq = transitions.maxSeq(payment.getId()) + 1;
        transitions.save(new PaymentTransition(payment.getId(), seq, from, next, reason, detail, now));

        var event = new PaymentStatusChanged(payment.getId(), payment.getPublicId(), from, next, reason, seq,
                payment.getAmountMinor(), payment.getCurrency(), payment.getOrderId(), payment.getGateway(),
                payment.getBank(), payment.getPaymentMethod(), now);
        events.publishEvent(event);
        return event;
    }

    static void validate(PaymentStatus from, PaymentStatus next, TransitionReason reason) {
        if (!from.canTransitionTo(next)) {
            throw new IllegalTransitionException(from, next, "not in the allowed set " + from.allowedNext());
        }
        if (next == PaymentStatus.SUCCESS && !reason.confirmsGatewayCharge()) {
            throw new IllegalTransitionException(from, next, "SUCCESS requires gateway evidence, got " + reason);
        }
        if (from == PaymentStatus.FAILED && next == PaymentStatus.SUCCESS
                && reason != TransitionReason.LATE_GATEWAY_CONFIRMATION) {
            throw new IllegalTransitionException(from, next,
                    "FAILED -> SUCCESS only on LATE_GATEWAY_CONFIRMATION, got " + reason);
        }
    }

    /** Records the initial CREATED row of the timeline. Called once, by PaymentCreator. */
    @Transactional(propagation = Propagation.MANDATORY)
    void recordCreation(Payment payment) {
        transitions.save(new PaymentTransition(payment.getId(), 1, null, PaymentStatus.CREATED,
                TransitionReason.CREATED, null, payment.getCreatedAt()));
    }
}
