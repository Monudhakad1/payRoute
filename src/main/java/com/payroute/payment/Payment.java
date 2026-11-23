package com.payroute.payment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

/**
 * A payment. Not exposed outside the payment package: other modules see {@link PaymentView}.
 *
 * <p>The status can be changed only through {@link #setStatus}, which is package-private and
 * called from exactly one place: {@link PaymentStateMachine#transitionTo}.
 */
@Entity
@Table(name = "payments")
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false)
    private String publicId;

    /** Minor units (paise). Never a double. */
    @Column(name = "amount_minor", nullable = false, updatable = false)
    private long amountMinor;

    @Column(nullable = false, updatable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentStatus status;

    private String gateway;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private String idempotencyKey;

    @Version
    private int version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "order_id", nullable = false, updatable = false)
    private String orderId;

    @Column(name = "payment_method", nullable = false, updatable = false)
    private String paymentMethod;

    @Column(nullable = false, updatable = false)
    private String bank;

    @Column(name = "request_hash", nullable = false, updatable = false)
    private String requestHash;

    @Column(name = "poll_count", nullable = false)
    private int pollCount;

    @Column(name = "next_poll_at")
    private Instant nextPollAt;

    protected Payment() {
        // JPA
    }

    Payment(String publicId, long amountMinor, String currency, String orderId, String paymentMethod,
            String bank, String idempotencyKey, String requestHash, Instant now) {
        if (amountMinor <= 0) {
            throw new IllegalArgumentException("amountMinor must be positive");
        }
        this.publicId = publicId;
        this.amountMinor = amountMinor;
        this.currency = currency;
        this.orderId = orderId;
        this.paymentMethod = paymentMethod;
        this.bank = bank;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.status = PaymentStatus.CREATED;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** The one mutator for status. Package-private; only PaymentStateMachine calls it. */
    void setStatus(PaymentStatus status, Instant now) {
        this.status = status;
        this.updatedAt = now;
    }

    void routeTo(String gateway, Instant now) {
        this.gateway = gateway;
        this.updatedAt = now;
    }

    void schedulePoll(Instant at) {
        this.nextPollAt = at;
    }

    void recordPoll(Instant next) {
        this.pollCount++;
        this.nextPollAt = next;
    }

    void clearPoll() {
        this.nextPollAt = null;
    }

    public Long getId() {
        return id;
    }

    public String getPublicId() {
        return publicId;
    }

    public long getAmountMinor() {
        return amountMinor;
    }

    public String getCurrency() {
        return currency;
    }

    public PaymentStatus getStatus() {
        return status;
    }

    public String getGateway() {
        return gateway;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public int getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public String getOrderId() {
        return orderId;
    }

    public String getPaymentMethod() {
        return paymentMethod;
    }

    public String getBank() {
        return bank;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public int getPollCount() {
        return pollCount;
    }

    public Instant getNextPollAt() {
        return nextPollAt;
    }

    public PaymentView toView() {
        return new PaymentView(id, publicId, amountMinor, currency, status, gateway, orderId,
                paymentMethod, bank, createdAt, updatedAt);
    }
}
