package com.payroute.payment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

import java.time.Instant;

/** One row of a payment's timeline. Written once, never updated. */
@Entity
@Immutable
@Table(name = "payment_transitions")
public class PaymentTransition {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "payment_id", nullable = false)
    private long paymentId;

    @Column(nullable = false)
    private int seq;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status")
    private PaymentStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", nullable = false)
    private PaymentStatus toStatus;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TransitionReason reason;

    private String detail;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    protected PaymentTransition() {
    }

    PaymentTransition(long paymentId, int seq, PaymentStatus fromStatus, PaymentStatus toStatus,
                      TransitionReason reason, String detail, Instant occurredAt) {
        this.paymentId = paymentId;
        this.seq = seq;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.reason = reason;
        this.detail = detail == null ? null : detail.substring(0, Math.min(detail.length(), 255));
        this.occurredAt = occurredAt;
    }

    public long getPaymentId() {
        return paymentId;
    }

    public int getSeq() {
        return seq;
    }

    public PaymentStatus getFromStatus() {
        return fromStatus;
    }

    public PaymentStatus getToStatus() {
        return toStatus;
    }

    public TransitionReason getReason() {
        return reason;
    }

    public String getDetail() {
        return detail;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }
}
