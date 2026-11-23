package com.payroute.payment;

/** Published in the creating transaction; processing starts only after it commits. */
public record PaymentCreated(long paymentId, String publicId) {
}
