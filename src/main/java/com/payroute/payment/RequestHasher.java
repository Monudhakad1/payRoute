package com.payroute.payment;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Fingerprint of a request body, to tell a genuine retry from a reused key with a new body. */
final class RequestHasher {

    private RequestHasher() {
    }

    static String hash(NewPayment p) {
        // Unit separator between fields: no field value can contain it, so no two
        // different requests can produce the same canonical string.
        String canonical = String.join("\u001f",
                Long.toString(p.amountMinor()), p.currency(), p.orderId(), p.paymentMethod(), p.bank());
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }
}
