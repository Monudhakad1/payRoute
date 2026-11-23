package com.payroute.api;

import com.payroute.payment.PaymentService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/payments")
class PaymentController {

    private final PaymentService payments;

    PaymentController(PaymentService payments) {
        this.payments = payments;
    }

    /**
     * Creates a payment, or returns the original one for a repeated Idempotency-Key with the
     * same body. Both answers are 201 with the same payment; a replay carries
     * {@code Idempotent-Replayed: true}.
     */
    @PostMapping
    ResponseEntity<PaymentResponse> create(
            @RequestHeader("Idempotency-Key")
            @Pattern(regexp = "[A-Za-z0-9_\\-:.]{1,100}", message = "must be 1-100 of [A-Za-z0-9_-:.]")
            String idempotencyKey,
            @Valid @RequestBody CreatePaymentRequest request) {
        var result = payments.createPayment(idempotencyKey, request.toNewPayment());
        return ResponseEntity.status(HttpStatus.CREATED)
                .header("Idempotent-Replayed", Boolean.toString(result.replayed()))
                .body(PaymentResponse.from(result.payment()));
    }

    @GetMapping("/{publicId}")
    PaymentResponse get(@PathVariable String publicId) {
        return PaymentResponse.from(payments.get(publicId));
    }
}
