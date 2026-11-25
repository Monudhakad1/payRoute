package com.payroute.gateway;

/**
 * Transport to one gateway. May throw any HTTP or network exception; {@link GatewayAdapter}
 * is responsible for turning those into outcomes, so none escape into payment logic.
 */
public interface GatewayClient {

    String name();

    GatewayWireResponse charge(ChargeRequest request);

    /** @return the status, or null if the gateway has no record of the reference (404) */
    GatewayWireResponse status(String reference);
}
