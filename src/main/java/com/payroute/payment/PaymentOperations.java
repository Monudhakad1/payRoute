package com.payroute.payment;

import com.payroute.ledger.LedgerService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;

/**
 * Deterministic operator actions. Called by humans, or by an approved agent proposal; never by
 * a model directly.
 */
@Service
public class PaymentOperations {

    private final PaymentRepository payments;
    private final PaymentStateMachine stateMachine;
    private final LedgerService ledger;
    private final Clock clock;

    PaymentOperations(PaymentRepository payments, PaymentStateMachine stateMachine, LedgerService ledger,
                      Clock clock) {
        this.payments = payments;
        this.stateMachine = stateMachine;
        this.ledger = ledger;
        this.clock = clock;
    }

    @Transactional
    public void markForReview(String publicId, String reason) {
        var payment = byPublicId(publicId);
        stateMachine.transitionTo(payment, PaymentStatus.MANUAL_REVIEW, TransitionReason.OPERATOR_MARKED_FOR_REVIEW,
                reason);
        payment.clearPoll();
    }

    /** Poll the gateway at the next resolver sweep instead of waiting for the backoff. */
    @Transactional
    public void pollNow(String publicId) {
        var payment = byPublicId(publicId);
        if (payment.getStatus() != PaymentStatus.PENDING) {
            throw new IllegalTransitionException(payment.getStatus(), PaymentStatus.PENDING, "only PENDING is polled");
        }
        payment.schedulePoll(clock.instant());
        payments.save(payment);
    }

    /** Manual review resolved from the gateway's settlement file. */
    @Transactional
    public void resolveFromSettlement(String publicId, boolean charged, String gateway) {
        var payment = byPublicId(publicId);
        if (charged) {
            String settledBy = gateway != null ? gateway : payment.getGateway();
            payment.routeTo(settledBy, clock.instant());
            stateMachine.transitionTo(payment, PaymentStatus.SUCCESS, TransitionReason.OPERATOR_SETTLEMENT_CONFIRMED);
            ledger.recordSettlement(payment.getId(), settledBy, payment.getAmountMinor());
        } else {
            stateMachine.transitionTo(payment, PaymentStatus.FAILED, TransitionReason.OPERATOR_SETTLEMENT_NOT_CHARGED);
        }
    }

    /** Ledger primitive for refunds: REFUNDED and the reversing entries in one transaction. */
    @Transactional
    public void refund(String publicId) {
        var payment = byPublicId(publicId);
        stateMachine.transitionTo(payment, PaymentStatus.REFUNDED, TransitionReason.REFUNDED);
        ledger.recordRefund(payment.getId());
    }

    private Payment byPublicId(String publicId) {
        return payments.findByPublicId(publicId).orElseThrow(() -> new PaymentNotFoundException(publicId));
    }
}
