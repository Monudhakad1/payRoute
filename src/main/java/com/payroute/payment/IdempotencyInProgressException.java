package com.payroute.payment;

/** Another request holding the same key has not finished yet. Maps to 409 with Retry-After. */
public class IdempotencyInProgressException extends RuntimeException {
    public IdempotencyInProgressException(String key) {
        super("A request with Idempotency-Key " + key + " is still in progress");
    }
}
