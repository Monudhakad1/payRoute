package com.payroute.payment;

/** What routing needs to know about a payment. */
record ProcessingContext(long paymentId, String bank, String paymentMethod, String amountBand) {
}
