package com.payroute.ledger;

public class LedgerAlreadyRecordedException extends RuntimeException {
    public LedgerAlreadyRecordedException(long paymentId, EntryType type) {
        super(type + " already recorded for payment " + paymentId);
    }
}
