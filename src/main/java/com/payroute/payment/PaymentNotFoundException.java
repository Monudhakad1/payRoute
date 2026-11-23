package com.payroute.payment;

public class PaymentNotFoundException extends RuntimeException {
    public PaymentNotFoundException(String publicId) {
        super("No payment " + publicId);
    }
}
