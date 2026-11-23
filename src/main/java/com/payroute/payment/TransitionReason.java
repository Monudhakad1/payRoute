package com.payroute.payment;

/** Why a status changed. Recorded on every transition and checked by the state machine. */
public enum TransitionReason {
    CREATED(false),
    PROCESSING_STARTED(false),
    GATEWAY_SUCCEEDED(true),
    GATEWAY_DECLINED(false),
    /** Timeout or ambiguous answer: the charge may or may not have happened. */
    GATEWAY_OUTCOME_UNKNOWN(false),
    NO_GATEWAY_AVAILABLE(false),
    /** Process died mid-call; the attempt's outcome must be asked of the gateway. */
    RECOVERED_STUCK_PROCESSING(false),
    RESOLVED_SUCCEEDED(true),
    RESOLVED_NOT_CHARGED(false),
    POLL_BUDGET_EXHAUSTED(false),
    OPERATOR_MARKED_FOR_REVIEW(false),
    /** A gateway reported success after the payment had been recorded as failed. */
    LATE_GATEWAY_CONFIRMATION(true),
    OPERATOR_SETTLEMENT_CONFIRMED(true),
    OPERATOR_SETTLEMENT_NOT_CHARGED(false),
    REFUNDED(false);

    private final boolean confirmsGatewayCharge;

    TransitionReason(boolean confirmsGatewayCharge) {
        this.confirmsGatewayCharge = confirmsGatewayCharge;
    }

    /** True only for reasons backed by evidence that money actually moved at a gateway. */
    public boolean confirmsGatewayCharge() {
        return confirmsGatewayCharge;
    }
}
