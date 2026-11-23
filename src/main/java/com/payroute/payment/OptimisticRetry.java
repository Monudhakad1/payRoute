package com.payroute.payment;

import org.springframework.dao.OptimisticLockingFailureException;

import java.util.function.Supplier;

/**
 * Re-runs a transactional step after a version conflict. Safe only because every step re-reads
 * the payment and re-validates the transition: the retry is a fresh decision, not a replay.
 */
final class OptimisticRetry {

    private static final int MAX_TRIES = 3;

    private OptimisticRetry() {
    }

    static <T> T call(Supplier<T> step) {
        OptimisticLockingFailureException last = null;
        for (int i = 0; i < MAX_TRIES; i++) {
            try {
                return step.get();
            } catch (OptimisticLockingFailureException e) {
                last = e;
            }
        }
        throw last;
    }

    static void run(Runnable step) {
        call(() -> {
            step.run();
            return null;
        });
    }
}
