package com.payroute.gateway;

/** Answer to "what happened to this charge reference?" from the gateway's status API. */
public sealed interface StatusOutcome {

    record Charged(String gatewayTxnId) implements StatusOutcome {
    }

    record NotCharged(String code) implements StatusOutcome {
    }

    /** The gateway has no record of the reference: the request never arrived. */
    record NotFound() implements StatusOutcome {
    }

    /** The status call itself failed; try again later. */
    record Unavailable(String reason) implements StatusOutcome {
    }
}
