package com.payroute.payment;

public enum AttemptStatus {
    /** Row written, gateway call about to be made or in flight. */
    INITIATED,
    SUCCEEDED,
    DECLINED,
    /** The request provably never reached the gateway. */
    ERRORED,
    TIMED_OUT,
    /** Ambiguous answer (5xx, malformed body): as unknown as a timeout. */
    UNKNOWN,
    /** Resolved later: the gateway confirms it did not charge. */
    NOT_CHARGED,
    /** Resolved later: the gateway confirms it did charge, and this charge settled the payment. */
    LATE_SUCCEEDED,
    /** The gateway charged, but the payment was already settled by another attempt: refund owed. */
    DUPLICATE_CHARGE;

    boolean isUnresolved() {
        return this == INITIATED || this == TIMED_OUT || this == UNKNOWN;
    }

    boolean isCharged() {
        return this == SUCCEEDED || this == LATE_SUCCEEDED || this == DUPLICATE_CHARGE;
    }
}
