package com.payroute.payment;

import org.springframework.stereotype.Service;

/**
 * A gateway tells us, after the fact, that it charged a reference. Whatever state the payment is
 * in, the result is exactly one settlement: the first confirmed charge settles the payment, any
 * other charge is flagged DUPLICATE_CHARGE for refund and never booked.
 */
@Service
public class LateConfirmationService {

    public enum Result { SETTLED, ALREADY_RECORDED, DUPLICATE_CHARGE, UNKNOWN_REFERENCE }

    private final PaymentAttemptRepository attempts;
    private final PaymentTransactions tx;

    LateConfirmationService(PaymentAttemptRepository attempts, PaymentTransactions tx) {
        this.attempts = attempts;
        this.tx = tx;
    }

    public Result confirmCharged(String gateway, String reference, String gatewayTxnId) {
        var attempt = attempts.findByReference(reference).filter(a -> a.getGateway().equals(gateway));
        if (attempt.isEmpty()) {
            return Result.UNKNOWN_REFERENCE;
        }
        long attemptId = attempt.get().getId();
        if (attempt.get().getStatus().isCharged()) {
            return Result.ALREADY_RECORDED;
        }
        OptimisticRetry.run(() -> tx.recordSuccess(attemptId, gatewayTxnId, null,
                TransitionReason.LATE_GATEWAY_CONFIRMATION, AttemptStatus.LATE_SUCCEEDED));
        var after = tx.loadAttempt(attemptId).getStatus();
        return after == AttemptStatus.DUPLICATE_CHARGE ? Result.DUPLICATE_CHARGE : Result.SETTLED;
    }
}
