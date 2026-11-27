package com.payroute.routing;

import java.util.Set;

/** What the payment module asks routing: the segment, and gateways already tried. */
public record RoutingRequest(String bank, String paymentMethod, String amountBand, Set<String> excluded) {

    public RoutingRequest {
        excluded = Set.copyOf(excluded);
    }
}
