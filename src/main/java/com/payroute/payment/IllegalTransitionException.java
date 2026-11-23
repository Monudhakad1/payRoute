package com.payroute.payment;

/** Unchecked: an illegal transition is a programming or concurrency error, not a recoverable case. */
public class IllegalTransitionException extends RuntimeException {

    private final PaymentStatus from;
    private final PaymentStatus to;

    public IllegalTransitionException(PaymentStatus from, PaymentStatus to, String why) {
        super("Illegal transition " + from + " -> " + to + ": " + why);
        this.from = from;
        this.to = to;
    }

    public PaymentStatus from() {
        return from;
    }

    public PaymentStatus to() {
        return to;
    }
}
