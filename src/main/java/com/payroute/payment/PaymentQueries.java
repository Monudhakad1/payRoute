package com.payroute.payment;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/** Read-only access to payments for the ops API and the agent's tools. */
@Service
@Transactional(readOnly = true)
public class PaymentQueries {

    private final PaymentRepository payments;
    private final PaymentAttemptRepository attempts;
    private final PaymentTransitionRepository transitions;

    PaymentQueries(PaymentRepository payments, PaymentAttemptRepository attempts,
                   PaymentTransitionRepository transitions) {
        this.payments = payments;
        this.attempts = attempts;
        this.transitions = transitions;
    }

    public Optional<PaymentTimeline> timeline(String publicId) {
        return payments.findByPublicId(publicId).map(p -> new PaymentTimeline(
                p.toView(),
                p.getIdempotencyKey(),
                p.getPollCount(),
                p.getNextPollAt(),
                attempts.findByPaymentIdOrderByAttemptNo(p.getId()).stream()
                        .map(a -> new PaymentTimeline.Attempt(a.getAttemptNo(), a.getGateway(), a.getReference(),
                                a.getStatus().name(), a.getOutcomeCode(), a.getGatewayTxnId(), a.getLatencyMs(),
                                a.getCreatedAt(), a.getUpdatedAt()))
                        .toList(),
                transitions.findByPaymentIdOrderBySeq(p.getId()).stream()
                        .map(t -> new PaymentTimeline.Transition(t.getSeq(),
                                t.getFromStatus() == null ? null : t.getFromStatus().name(),
                                t.getToStatus().name(), t.getReason().name(), t.getDetail(), t.getOccurredAt()))
                        .toList()));
    }

    public Optional<PaymentView> byPublicId(String publicId) {
        return payments.findByPublicId(publicId).map(Payment::toView);
    }
}
