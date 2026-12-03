package com.payroute.agent;

/**
 * What the agent may propose. Every one is executed, after approval, by existing deterministic
 * code. None moves money: there is no refund, settlement or ledger action here, by design.
 */
public enum ProposalAction {
    /** Force the gateway's circuit open: routing stops sending it traffic. Target: gateway. */
    PAUSE_GATEWAY,
    /** Return a paused gateway to normal circuit-breaker control. Target: gateway. */
    RESUME_GATEWAY,
    /** Ask the gateway about a PENDING payment at the next resolver sweep. Target: payment id. */
    POLL_PAYMENT,
    /** Move a payment to MANUAL_REVIEW for a human. Target: payment id. */
    MARK_FOR_REVIEW;

    public boolean targetsGateway() {
        return this == PAUSE_GATEWAY || this == RESUME_GATEWAY;
    }
}
