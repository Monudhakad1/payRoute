package com.payroute.payment;

import com.payroute.gateway.ChargeRequest;
import com.payroute.ledger.LedgerService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

/**
 * Every database step of processing, each in its own transaction. Kept in a separate bean from
 * {@link PaymentProcessor} so each call goes through the Spring proxy, and so no transaction is
 * ever held open across a gateway call.
 *
 * <p>Methods take ids and re-read state, so a caller that hits an optimistic-lock conflict can
 * call again and the transition is re-validated against the current status, not replayed blindly.
 */
@Component
class PaymentTransactions {

    private final PaymentRepository payments;
    private final PaymentAttemptRepository attempts;
    private final PaymentStateMachine stateMachine;
    private final LedgerService ledger;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final Duration firstPollDelay;

    PaymentTransactions(PaymentRepository payments, PaymentAttemptRepository attempts,
                        PaymentStateMachine stateMachine, LedgerService ledger, ApplicationEventPublisher events,
                        Clock clock, @Value("${payroute.resolver.first-poll-delay:2s}") Duration firstPollDelay) {
        this.payments = payments;
        this.attempts = attempts;
        this.stateMachine = stateMachine;
        this.ledger = ledger;
        this.events = events;
        this.clock = clock;
        this.firstPollDelay = firstPollDelay;
    }

    /** CREATED -> PROCESSING. The version check makes this a claim: only one processor wins. */
    @Transactional
    public Optional<ProcessingContext> startProcessing(long paymentId) {
        var payment = load(paymentId);
        if (payment.getStatus() != PaymentStatus.CREATED) {
            return Optional.empty();
        }
        stateMachine.transitionTo(payment, PaymentStatus.PROCESSING, TransitionReason.PROCESSING_STARTED);
        return Optional.of(new ProcessingContext(payment.getId(), payment.getBank(), payment.getPaymentMethod(),
                AmountBand.of(payment.getAmountMinor())));
    }

    @Transactional
    public AttemptTicket openAttempt(long paymentId, String gateway) {
        var payment = load(paymentId);
        if (payment.getStatus() != PaymentStatus.PROCESSING) {
            throw new IllegalTransitionException(payment.getStatus(), PaymentStatus.PROCESSING,
                    "cannot open an attempt outside PROCESSING");
        }
        int attemptNo = attempts.countByPaymentId(paymentId) + 1;
        String reference = payment.getPublicId() + "_a" + attemptNo;
        var now = clock.instant();
        var attempt = attempts.save(new PaymentAttempt(paymentId, attemptNo, gateway, reference, now));
        payment.routeTo(gateway, now);
        payments.save(payment);
        var charge = new ChargeRequest(reference, payment.getAmountMinor(), payment.getCurrency(), payment.getBank(),
                payment.getPaymentMethod());
        return new AttemptTicket(attempt.getId(), paymentId, gateway, charge);
    }

    /**
     * The gateway confirmed the charge: SUCCESS and the ledger settlement in one transaction.
     * If the payment was already settled by another attempt, this charge is a duplicate owed a
     * refund, and no second ledger entry is written.
     */
    @Transactional
    public void recordSuccess(long attemptId, String gatewayTxnId, Duration latency, TransitionReason reason,
                              AttemptStatus successStatus) {
        var attempt = loadAttempt(attemptId);
        if (attempt.getStatus().isCharged()) {
            return; // already recorded: idempotent
        }
        var payment = load(attempt.getPaymentId());
        var now = clock.instant();
        if (payment.getStatus() == PaymentStatus.SUCCESS || payment.getStatus() == PaymentStatus.REFUNDED) {
            attempt.resolve(AttemptStatus.DUPLICATE_CHARGE, "already_settled", gatewayTxnId, latency, now);
            attempts.saveAndFlush(attempt);
            return;
        }
        attempt.resolve(successStatus, null, gatewayTxnId, latency, now);
        attempts.saveAndFlush(attempt); // unique (gateway, txn id) surfaces a duplicate txn id here
        payment.routeTo(attempt.getGateway(), now);
        stateMachine.transitionTo(payment, PaymentStatus.SUCCESS, reason, attempt.getReference());
        ledger.recordSettlement(payment.getId(), attempt.getGateway(), payment.getAmountMinor());
        payment.clearPoll();
        publishResolved(payment, attempt, true);
    }

    @Transactional
    public void recordDecline(long attemptId, String code, Duration latency, boolean finalAttempt) {
        var attempt = loadAttempt(attemptId);
        var payment = load(attempt.getPaymentId());
        attempt.resolve(AttemptStatus.DECLINED, code, null, latency, clock.instant());
        attempts.save(attempt);
        if (finalAttempt) {
            stateMachine.transitionTo(payment, PaymentStatus.FAILED, TransitionReason.GATEWAY_DECLINED, code);
        }
        publishResolved(payment, attempt, false);
    }

    /** The request never reached the gateway. Safe to fail over. */
    @Transactional
    public void recordCertainError(long attemptId, String reason, Duration latency, boolean finalAttempt) {
        var attempt = loadAttempt(attemptId);
        var payment = load(attempt.getPaymentId());
        attempt.resolve(AttemptStatus.ERRORED, reason, null, latency, clock.instant());
        attempts.save(attempt);
        if (finalAttempt) {
            stateMachine.transitionTo(payment, PaymentStatus.FAILED, TransitionReason.NO_GATEWAY_AVAILABLE, reason);
        }
        if (!"circuit_open".equals(reason)) {
            publishResolved(payment, attempt, false);
        }
    }

    /** Timeout or ambiguous answer: PENDING, no ledger entry, no failover (rule 5). */
    @Transactional
    public void recordUnknown(long attemptId, AttemptStatus status, String code, Duration latency) {
        var attempt = loadAttempt(attemptId);
        var payment = load(attempt.getPaymentId());
        var now = clock.instant();
        attempt.resolve(status, code, null, latency, now);
        attempts.save(attempt);
        stateMachine.transitionTo(payment, PaymentStatus.PENDING, TransitionReason.GATEWAY_OUTCOME_UNKNOWN, code);
        payment.schedulePoll(now.plus(firstPollDelay));
        payments.save(payment);
    }

    /** The gateway confirms it never charged this reference. */
    @Transactional
    public void resolveNotCharged(long attemptId, String code) {
        var attempt = loadAttempt(attemptId);
        var payment = load(attempt.getPaymentId());
        if (payment.getStatus() != PaymentStatus.PENDING) {
            return;
        }
        attempt.resolve(AttemptStatus.NOT_CHARGED, code, null, null, clock.instant());
        attempts.save(attempt);
        stateMachine.transitionTo(payment, PaymentStatus.FAILED, TransitionReason.RESOLVED_NOT_CHARGED, code);
        payment.clearPoll();
        publishResolved(payment, attempt, false);
    }

    /**
     * Claims PENDING payments that are due, for this resolver instance only. SKIP LOCKED means two
     * instances never claim the same row; pushing next_poll_at forward by a lease (and bumping
     * the version) keeps a claimed row away from everyone else while it is polled.
     */
    @Transactional
    public java.util.List<Long> claimDue(int batch, Duration lease) {
        var now = clock.instant();
        var ids = payments.lockDueForPoll(now, batch);
        if (!ids.isEmpty()) {
            payments.leasePoll(ids, now.plus(lease));
        }
        return ids;
    }

    /** What to ask the gateway about: the latest unresolved attempt, or the latest attempt. */
    @Transactional(readOnly = true)
    public Optional<PollTarget> pollTarget(long paymentId) {
        var payment = load(paymentId);
        if (payment.getStatus() != PaymentStatus.PENDING) {
            return Optional.empty();
        }
        var all = attempts.findByPaymentIdOrderByAttemptNo(paymentId);
        if (all.isEmpty()) {
            return Optional.empty();
        }
        var target = all.reversed().stream().filter(a -> a.getStatus().isUnresolved()).findFirst()
                .orElse(all.getLast());
        return Optional.of(new PollTarget(paymentId, target.getId(), target.getGateway(), target.getReference(),
                target.getCreatedAt(), payment.getPollCount()));
    }

    /**
     * One more unanswered poll. Exponential backoff; once the budget is spent the payment goes
     * to manual review, still with no ledger entry.
     */
    @Transactional
    public void reschedulePoll(long paymentId, int budget, Duration base, Duration max) {
        var payment = load(paymentId);
        if (payment.getStatus() != PaymentStatus.PENDING) {
            return;
        }
        var now = clock.instant();
        int polls = payment.getPollCount() + 1;
        if (polls >= budget) {
            payment.recordPoll(null);
            stateMachine.transitionTo(payment, PaymentStatus.MANUAL_REVIEW, TransitionReason.POLL_BUDGET_EXHAUSTED,
                    polls + " polls without a definite answer");
            return;
        }
        long delayMs = Math.min(max.toMillis(), base.toMillis() * (1L << Math.min(polls, 20)));
        payment.recordPoll(now.plusMillis(delayMs));
        payments.save(payment);
    }

    /** The process died mid-flight. Whatever was in flight is now unknown and must be asked about. */
    @Transactional
    public void recoverStuckProcessing(long paymentId, java.time.Instant cutoff) {
        var payment = load(paymentId);
        if (payment.getStatus() != PaymentStatus.PROCESSING || !payment.getUpdatedAt().isBefore(cutoff)) {
            return;
        }
        var now = clock.instant();
        var latest = attempts.findFirstByPaymentIdOrderByAttemptNoDesc(paymentId);
        if (latest.isPresent() && latest.get().getStatus().isUnresolved()) {
            var attempt = latest.get();
            attempt.resolve(AttemptStatus.UNKNOWN, "process_interrupted", null, null, now);
            attempts.save(attempt);
            stateMachine.transitionTo(payment, PaymentStatus.PENDING, TransitionReason.RECOVERED_STUCK_PROCESSING,
                    attempt.getReference());
            payment.schedulePoll(now);
            payments.save(payment);
        } else {
            // Nothing in flight: no gateway can have charged for an attempt that was never sent.
            stateMachine.transitionTo(payment, PaymentStatus.FAILED, TransitionReason.NO_GATEWAY_AVAILABLE,
                    "interrupted_between_attempts");
        }
    }

    @Transactional
    public void failNoGateway(long paymentId, String detail) {
        var payment = load(paymentId);
        stateMachine.transitionTo(payment, PaymentStatus.FAILED, TransitionReason.NO_GATEWAY_AVAILABLE, detail);
    }

    private void publishResolved(Payment payment, PaymentAttempt attempt, boolean success) {
        events.publishEvent(new AttemptResolved(attempt.getGateway(), payment.getBank(), payment.getPaymentMethod(),
                AmountBand.of(payment.getAmountMinor()), success, clock.instant()));
    }

    Payment load(long paymentId) {
        return payments.findById(paymentId)
                .orElseThrow(() -> new PaymentNotFoundException(Long.toString(paymentId)));
    }

    PaymentAttempt loadAttempt(long attemptId) {
        return attempts.findById(attemptId)
                .orElseThrow(() -> new IllegalStateException("no attempt " + attemptId));
    }
}
