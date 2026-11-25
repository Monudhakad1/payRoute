package com.payroute.gateway;

/** What is sent to a gateway. {@code reference} is unique per attempt and makes the call idempotent. */
public record ChargeRequest(String reference, long amountMinor, String currency, String bank, String paymentMethod) {
}
