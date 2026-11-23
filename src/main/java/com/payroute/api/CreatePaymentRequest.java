package com.payroute.api;

import com.payroute.payment.NewPayment;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * POST /v1/payments body. JSON is snake_case: {@code {"amount_minor": 425000, "currency":
 * "INR", "order_id": "ord_99812"}}. A fractional amount is rejected by Jackson
 * ({@code accept-float-as-int: false}) instead of being silently truncated.
 */
public record CreatePaymentRequest(
        @Positive long amountMinor,
        @NotBlank @SupportedCurrency String currency,
        @NotBlank @Size(max = 64) String orderId,
        @Size(max = 20) @Pattern(regexp = "card|upi|netbanking|wallet") String paymentMethod,
        @Size(max = 20) @Pattern(regexp = "[A-Z0-9_]+") String bank) {

    public NewPayment toNewPayment() {
        return new NewPayment(amountMinor, currency, orderId,
                paymentMethod == null ? "card" : paymentMethod,
                bank == null ? "UNKNOWN" : bank);
    }
}
