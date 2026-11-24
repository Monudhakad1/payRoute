package com.payroute.ledger;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;

/**
 * Double-entry ledger. Writes require the caller's transaction (MANDATORY), because a ledger
 * write is only ever correct alongside the terminal state change it accounts for (rule 3).
 *
 * <p>Accounts: a settlement debits {@code gateway_receivable:<gateway>} (the gateway owes us)
 * and credits {@code merchant_payable} (we owe the merchant). A refund writes the reverse.
 */
@Service
public class LedgerService {

    static final String MERCHANT_PAYABLE = "merchant_payable";

    private final LedgerEntryRepository entries;
    private final Clock clock;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    LedgerService(LedgerEntryRepository entries, Clock clock, org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.entries = entries;
        this.clock = clock;
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordSettlement(long paymentId, String gateway, long amountMinor) {
        requirePositive(amountMinor);
        if (entries.existsByPaymentIdAndEntryType(paymentId, EntryType.SETTLEMENT)) {
            // The unique constraint would reject it anyway; failing here keeps the cause readable.
            throw new LedgerAlreadyRecordedException(paymentId, EntryType.SETTLEMENT);
        }
        var now = clock.instant();
        entries.save(LedgerEntry.debit(paymentId, EntryType.SETTLEMENT, receivable(gateway), amountMinor, now));
        entries.save(LedgerEntry.credit(paymentId, EntryType.SETTLEMENT, MERCHANT_PAYABLE, amountMinor, now));
        entries.flush();
    }

    /** Reverses a settlement with new entries; the original entries are never touched. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordRefund(long paymentId) {
        var settlement = entries.findByPaymentIdOrderById(paymentId).stream()
                .filter(e -> e.getEntryType() == EntryType.SETTLEMENT).toList();
        if (settlement.isEmpty()) {
            throw new IllegalStateException("no settlement to refund for payment " + paymentId);
        }
        if (entries.existsByPaymentIdAndEntryType(paymentId, EntryType.REFUND)) {
            throw new LedgerAlreadyRecordedException(paymentId, EntryType.REFUND);
        }
        var now = clock.instant();
        for (var leg : settlement) {
            var reversal = leg.getDebitMinor() > 0
                    ? LedgerEntry.credit(paymentId, EntryType.REFUND, leg.getAccount(), leg.getDebitMinor(), now)
                    : LedgerEntry.debit(paymentId, EntryType.REFUND, leg.getAccount(), leg.getCreditMinor(), now);
            entries.save(reversal);
        }
        entries.flush();
    }

    @Transactional(readOnly = true)
    public List<LedgerEntryView> entriesFor(long paymentId) {
        return entries.findByPaymentIdOrderById(paymentId).stream().map(LedgerEntry::toView).toList();
    }

    /** Entries for a payment identified by its public id (as carried on lifecycle events). */
    @Transactional(readOnly = true)
    public List<LedgerEntryView> entriesForPublicId(String publicId) {
        return jdbc.query("""
                SELECT le.* FROM ledger_entries le JOIN payments p ON p.id = le.payment_id
                WHERE p.public_id = ? ORDER BY le.id
                """, (rs, i) -> new LedgerEntryView(rs.getLong("id"), rs.getLong("payment_id"),
                EntryType.valueOf(rs.getString("entry_type")), rs.getString("account"), rs.getLong("debit_minor"),
                rs.getLong("credit_minor"), rs.getTimestamp("created_at").toInstant()), publicId);
    }

    @Transactional(readOnly = true)
    public long countFor(long paymentId) {
        return entries.countByPaymentId(paymentId);
    }

    /** Debits minus credits across the whole ledger, computed by the database. Must be 0. */
    @Transactional(readOnly = true)
    public long imbalance() {
        return entries.imbalance().longValueExact();
    }

    /** Debits minus credits for a set of entries, with overflow detection. */
    public static long balance(List<LedgerEntryView> legs) {
        long sum = 0;
        for (var leg : legs) {
            sum = Math.addExact(sum, leg.debitMinor());
            sum = Math.subtractExact(sum, leg.creditMinor());
        }
        return sum;
    }

    static String receivable(String gateway) {
        return "gateway_receivable:" + gateway;
    }

    private static void requirePositive(long amountMinor) {
        if (amountMinor <= 0) {
            throw new IllegalArgumentException("amountMinor must be positive");
        }
    }
}
