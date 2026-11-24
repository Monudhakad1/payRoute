package com.payroute.ledger;

import java.time.Instant;

public record LedgerEntryView(long id, long paymentId, EntryType entryType, String account, long debitMinor,
                              long creditMinor, Instant createdAt) {
}
