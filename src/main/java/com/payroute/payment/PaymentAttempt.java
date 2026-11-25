package com.payroute.payment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Duration;
import java.time.Instant;

/** One call to one gateway for one payment. Written before the call is made. */
@Entity
@Table(name = "payment_attempts")
public class PaymentAttempt {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "payment_id", nullable = false, updatable = false)
    private long paymentId;

    @Column(name = "attempt_no", nullable = false, updatable = false)
    private int attemptNo;

    @Column(nullable = false, updatable = false)
    private String gateway;

    @Column(nullable = false, updatable = false)
    private String reference;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AttemptStatus status;

    @Column(name = "outcome_code")
    private String outcomeCode;

    @Column(name = "gateway_txn_id")
    private String gatewayTxnId;

    @Column(name = "latency_ms")
    private Integer latencyMs;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PaymentAttempt() {
    }

    PaymentAttempt(long paymentId, int attemptNo, String gateway, String reference, Instant now) {
        this.paymentId = paymentId;
        this.attemptNo = attemptNo;
        this.gateway = gateway;
        this.reference = reference;
        this.status = AttemptStatus.INITIATED;
        this.createdAt = now;
        this.updatedAt = now;
    }

    void resolve(AttemptStatus status, String outcomeCode, String gatewayTxnId, Duration latency, Instant now) {
        this.status = status;
        this.outcomeCode = outcomeCode;
        if (gatewayTxnId != null) {
            this.gatewayTxnId = gatewayTxnId;
        }
        if (latency != null) {
            this.latencyMs = (int) Math.min(Integer.MAX_VALUE, latency.toMillis());
        }
        this.updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    public long getPaymentId() {
        return paymentId;
    }

    public int getAttemptNo() {
        return attemptNo;
    }

    public String getGateway() {
        return gateway;
    }

    public String getReference() {
        return reference;
    }

    public AttemptStatus getStatus() {
        return status;
    }

    public String getOutcomeCode() {
        return outcomeCode;
    }

    public String getGatewayTxnId() {
        return gatewayTxnId;
    }

    public Integer getLatencyMs() {
        return latencyMs;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
