package com.payroute.payment;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Payment lifecycle. Each status carries its own legal next states, so the rules live in
 * one table instead of switches scattered through the code.
 */
public enum PaymentStatus {
    CREATED,
    PROCESSING,
    /** The outcome is unknown: a gateway timed out or answered ambiguously. Never failed over. */
    PENDING,
    SUCCESS,
    FAILED,
    /** Resolution budget exhausted; a human decides from the settlement file. */
    MANUAL_REVIEW,
    REFUNDED;

    private static final Map<PaymentStatus, Set<PaymentStatus>> NEXT = new EnumMap<>(PaymentStatus.class);

    static {
        NEXT.put(CREATED, EnumSet.of(PROCESSING, FAILED));
        NEXT.put(PROCESSING, EnumSet.of(SUCCESS, FAILED, PENDING));
        NEXT.put(PENDING, EnumSet.of(SUCCESS, FAILED, MANUAL_REVIEW));
        NEXT.put(MANUAL_REVIEW, EnumSet.of(SUCCESS, FAILED));
        // Only on explicit gateway confirmation of a late charge; see PaymentStateMachine.
        NEXT.put(FAILED, EnumSet.of(SUCCESS));
        NEXT.put(SUCCESS, EnumSet.of(REFUNDED));
        NEXT.put(REFUNDED, EnumSet.noneOf(PaymentStatus.class));
    }

    public Set<PaymentStatus> allowedNext() {
        return EnumSet.copyOf(NEXT.get(this));
    }

    public boolean canTransitionTo(PaymentStatus next) {
        return NEXT.get(this).contains(next);
    }

    /** No further automatic processing happens from these states. */
    public boolean isTerminal() {
        return this == SUCCESS || this == FAILED || this == REFUNDED;
    }
}
