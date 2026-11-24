package com.payroute.ledger;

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

/**
 * One leg of a double entry. Immutable at three levels: no setters and no mutating method
 * here, {@code @Immutable} so Hibernate never issues an UPDATE, and database triggers that
 * reject UPDATE and DELETE on the table.
 */
@Entity
@Immutable
@Table(name = "ledger_entries")
public class LedgerEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "payment_id", nullable = false, updatable = false)
    private long paymentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_type", nullable = false, updatable = false)
    private EntryType entryType;

    @Column(nullable = false, updatable = false)
    private String account;

    @Column(name = "debit_minor", nullable = false, updatable = false)
    private long debitMinor;

    @Column(name = "credit_minor", nullable = false, updatable = false)
    private long creditMinor;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected LedgerEntry() {
    }

    private LedgerEntry(long paymentId, EntryType entryType, String account, long debitMinor, long creditMinor,
                        Instant createdAt) {
        if (debitMinor < 0 || creditMinor < 0 || (debitMinor == 0) == (creditMinor == 0)) {
            throw new IllegalArgumentException("exactly one of debit or credit must be positive");
        }
        this.paymentId = paymentId;
        this.entryType = entryType;
        this.account = account;
        this.debitMinor = debitMinor;
        this.creditMinor = creditMinor;
        this.createdAt = createdAt;
    }

    static LedgerEntry debit(long paymentId, EntryType type, String account, long amountMinor, Instant at) {
        return new LedgerEntry(paymentId, type, account, amountMinor, 0, at);
    }

    static LedgerEntry credit(long paymentId, EntryType type, String account, long amountMinor, Instant at) {
        return new LedgerEntry(paymentId, type, account, 0, amountMinor, at);
    }

    public Long getId() {
        return id;
    }

    public long getPaymentId() {
        return paymentId;
    }

    public EntryType getEntryType() {
        return entryType;
    }

    public String getAccount() {
        return account;
    }

    public long getDebitMinor() {
        return debitMinor;
    }

    public long getCreditMinor() {
        return creditMinor;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public LedgerEntryView toView() {
        return new LedgerEntryView(id, paymentId, entryType, account, debitMinor, creditMinor, createdAt);
    }
}
