package com.payroute.payment;

/** The key was used before with a different request body. Maps to 409. */
public class IdempotencyConflictException extends RuntimeException {
    public IdempotencyConflictException(String key) {
        super("Idempotency-Key " + key + " was already used with a different request body");
    }
}
