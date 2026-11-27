package com.payroute.routing;

import java.time.Duration;

/**
 * Exponential decay: an observation's weight halves roughly every 0.69 * tau. The same formula
 * runs in Java (on read) and in the Redis Lua script (on write).
 */
public final class Decay {

    private Decay() {
    }

    public static double factor(long elapsedMillis, Duration tau) {
        if (elapsedMillis <= 0) {
            return 1.0;
        }
        return Math.exp(-(double) elapsedMillis / tau.toMillis());
    }
}
