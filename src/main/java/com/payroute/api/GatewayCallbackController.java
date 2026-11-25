package com.payroute.api;

import com.payroute.payment.LateConfirmationService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Gateways report charges after the fact here (a success after a timeout, or a charge they
 * first declined). Authenticated with a shared secret per deployment.
 */
@RestController
class GatewayCallbackController {

    record Callback(String reference, String status, String gatewayTxnId) {
    }

    record CallbackResult(String result) {
    }

    private final LateConfirmationService confirmations;
    private final byte[] secret;

    GatewayCallbackController(LateConfirmationService confirmations,
                              @Value("${payroute.gateway-callback.secret}") String secret) {
        this.confirmations = confirmations;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/v1/gateway-callbacks/{gateway}")
    ResponseEntity<CallbackResult> callback(@PathVariable String gateway,
                                            @RequestHeader(value = "X-Gateway-Secret", required = false) String given,
                                            @RequestBody Callback callback) {
        if (given == null || !MessageDigest.isEqual(secret, given.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (!"SUCCEEDED".equals(callback.status()) || callback.gatewayTxnId() == null) {
            // Only confirmed charges change anything; a late "declined" adds no information.
            return ResponseEntity.ok(new CallbackResult("IGNORED"));
        }
        var result = confirmations.confirmCharged(gateway, callback.reference(), callback.gatewayTxnId());
        return ResponseEntity.ok(new CallbackResult(result.name()));
    }
}
