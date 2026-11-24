package com.payroute.ledger;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Debits minus credits across the whole ledger must be zero. Exposed as a gauge so Prometheus
 * alerts on any non-zero value; logged at ERROR so it is never silent.
 */
@Component
public class LedgerInvariantCheck {

    private static final Logger log = LoggerFactory.getLogger(LedgerInvariantCheck.class);

    private final LedgerService ledger;
    private final AtomicLong lastImbalance = new AtomicLong();

    LedgerInvariantCheck(LedgerService ledger, MeterRegistry meters) {
        this.ledger = ledger;
        Gauge.builder("payroute.ledger.imbalance", lastImbalance, AtomicLong::get)
                .description("SUM(debit_minor) - SUM(credit_minor); must be 0")
                .register(meters);
    }

    public long runOnce() {
        long imbalance = ledger.imbalance();
        lastImbalance.set(imbalance);
        if (imbalance != 0) {
            log.error("LEDGER IMBALANCE: debits - credits = {} paise", imbalance);
        }
        return imbalance;
    }
}
