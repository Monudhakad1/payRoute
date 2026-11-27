package com.payroute.routing;

import java.time.Instant;

/** Context passed to an algorithm. Pure data, so algorithms run identically in the simulator. */
public record DecisionContext(String bank, String paymentMethod, String amountBand, Instant now) {
}
