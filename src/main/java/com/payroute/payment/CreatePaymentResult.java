package com.payroute.payment;

/** The payment, and whether this call created it or replayed an earlier request. */
public record CreatePaymentResult(PaymentView payment, boolean replayed) {
}
