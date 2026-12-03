package com.payroute.agent;

/** The root-cause categories the agent must choose from; the eval scores against these. */
public enum RootCause {
    /** One gateway is down: near-zero success, errors, breaker usually open. */
    GATEWAY_OUTAGE,
    /** One gateway succeeds less across all banks, with retryable declines. */
    GATEWAY_DEGRADATION,
    /** One gateway answers too slowly: timeouts and PENDING payments, high p99. */
    GATEWAY_TIMEOUTS,
    /** One bank fails on one gateway while that bank is healthy elsewhere. */
    BANK_SPECIFIC_FAILURE,
    /** Customer-side declines (insufficient funds and the like) spread across every gateway: not a system fault. */
    CUSTOMER_DECLINES,
    /** Nothing is wrong. */
    NO_INCIDENT
}
