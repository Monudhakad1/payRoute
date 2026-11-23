package com.payroute.payment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.Optional;

/**
 * Idempotent payment creation.
 *
 * <p>Order of defences: Redis claim (fast path, absorbs concurrent duplicates), then the
 * database unique constraint (the guarantee). Every path ends by reading the single row that
 * owns the key and comparing request fingerprints.
 *
 * <p>{@code createPayment} is deliberately not {@code @Transactional}: the insert runs in
 * {@link PaymentCreator#insert}'s own transaction, so a duplicate-key failure rolls back only
 * that transaction and the winning row can then be read cleanly.
 */
@Service
public class PaymentService {

    private final PaymentCreator creator;
    private final IdempotencyGuard guard;
    private final PaymentRepository payments;
    private final Duration waitForWinner;

    PaymentService(PaymentCreator creator, IdempotencyGuard guard, PaymentRepository payments,
                   @Value("${payroute.idempotency.wait-for-winner:5s}") Duration waitForWinner) {
        this.creator = creator;
        this.guard = guard;
        this.payments = payments;
        this.waitForWinner = waitForWinner;
    }

    public CreatePaymentResult createPayment(String idempotencyKey, NewPayment request) {
        String hash = RequestHasher.hash(request);

        var claim = guard.claim(idempotencyKey, hash);
        if (claim == IdempotencyGuard.Claim.HELD_BY_OTHER) {
            // Someone else is inserting. Wait for their row rather than racing them.
            var winner = awaitRow(idempotencyKey)
                    .orElseThrow(() -> new IdempotencyInProgressException(idempotencyKey));
            return replay(winner, hash, idempotencyKey);
        }

        try {
            var created = creator.insert(idempotencyKey, hash, request);
            if (claim == IdempotencyGuard.Claim.CLAIMED) {
                guard.confirm(idempotencyKey, hash);
            }
            return new CreatePaymentResult(created.toView(), false);
        } catch (DataIntegrityViolationException duplicate) {
            // Lost the race at the database (Redis down, or a claim that expired mid-flight).
            var winner = payments.findByIdempotencyKey(idempotencyKey).orElseThrow(() -> duplicate);
            return replay(winner, hash, idempotencyKey);
        } catch (RuntimeException e) {
            if (claim == IdempotencyGuard.Claim.CLAIMED) {
                guard.release(idempotencyKey);
            }
            throw e;
        }
    }

    @Transactional(readOnly = true)
    public PaymentView get(String publicId) {
        return payments.findByPublicId(publicId).map(Payment::toView)
                .orElseThrow(() -> new PaymentNotFoundException(publicId));
    }

    private CreatePaymentResult replay(Payment existing, String hash, String key) {
        if (!existing.getRequestHash().equals(hash)) {
            throw new IdempotencyConflictException(key);
        }
        return new CreatePaymentResult(existing.toView(), true);
    }

    /** Polls for the winner's row. Cheap on virtual threads; bounded so a crashed winner cannot hang us. */
    private Optional<Payment> awaitRow(String key) {
        long deadline = System.nanoTime() + waitForWinner.toNanos();
        long sleepMs = 5;
        while (true) {
            var row = payments.findByIdempotencyKey(key);
            if (row.isPresent() || System.nanoTime() > deadline) {
                return row;
            }
            try {
                Thread.sleep(sleepMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
            sleepMs = Math.min(sleepMs * 2, 100);
        }
    }
}
