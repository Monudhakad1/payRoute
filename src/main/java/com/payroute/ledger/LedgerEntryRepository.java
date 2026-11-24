package com.payroute.ledger;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.math.BigDecimal;
import java.util.List;

interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    List<LedgerEntry> findByPaymentIdOrderById(long paymentId);

    boolean existsByPaymentIdAndEntryType(long paymentId, EntryType entryType);

    long countByPaymentId(long paymentId);

    /** SUM over BIGINT is DECIMAL in MySQL; converted with longValueExact so overflow throws. */
    @Query(value = "SELECT COALESCE(SUM(debit_minor), 0) - COALESCE(SUM(credit_minor), 0) FROM ledger_entries",
            nativeQuery = true)
    BigDecimal imbalance();
}
