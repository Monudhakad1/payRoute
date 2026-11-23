package com.payroute.payment;

/** A validated, normalised payment request, as the payment module accepts it. */
public record NewPayment(long amountMinor, String currency, String orderId, String paymentMethod, String bank) {

    public NewPayment {
        if (amountMinor <= 0) {
            throw new IllegalArgumentException("amountMinor must be positive");
        }
    }
}
