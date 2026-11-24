package com.payroute.payment;

import com.payroute.ledger.EntryType;
import com.payroute.ledger.LedgerEntryView;
import com.payroute.ledger.LedgerService;
import com.payroute.support.StubGateway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Phase 4: double-entry ledger, driven through the real payment flow. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LedgerTest extends AbstractFlowTest {

    @Autowired
    PaymentOperations operations;

    @Test
    void successfulPaymentWritesBalancedEntries() {
        var p = fixtures.create(425000);
        processor.process(p.id());

        assertThat(fixtures.status(p.id())).isEqualTo(PaymentStatus.SUCCESS);
        var legs = ledger.entriesFor(p.id());
        assertThat(legs).hasSize(2);
        assertThat(legs).allSatisfy(l -> assertThat(l.entryType()).isEqualTo(EntryType.SETTLEMENT));
        assertThat(legs).extracting(LedgerEntryView::debitMinor).containsExactlyInAnyOrder(425000L, 0L);
        assertThat(legs).extracting(LedgerEntryView::creditMinor).containsExactlyInAnyOrder(0L, 425000L);
        String gateway = fixtures.view(p.id()).gateway();
        assertThat(legs).extracting(LedgerEntryView::account)
                .containsExactlyInAnyOrder("gateway_receivable:" + gateway, "merchant_payable");
        assertThat(LedgerService.balance(legs)).isZero();
    }

    @Test
    void failedPaymentWritesNoEntries() {
        allGateways(ref -> StubGateway.decline(ref, "insufficient_funds"));
        var p = fixtures.create(1000);
        processor.process(p.id());

        assertThat(fixtures.status(p.id())).isEqualTo(PaymentStatus.FAILED);
        assertThat(ledger.entriesFor(p.id())).isEmpty();
        assertThat(totalCharges()).isEqualTo(1); // hard decline: no failover
    }

    @Test
    void ledgerSumIsZeroAfterMixedWorkload() {
        var random = new Random(42);
        allGateways(ref -> switch (Math.abs(ref.hashCode()) % 4) {
            case 0 -> StubGateway.decline(ref, "insufficient_funds");
            case 1 -> StubGateway.decline(ref, "gateway_unavailable");
            default -> StubGateway.succeed(ref);
        });
        int refunds = 0;
        for (int i = 0; i < 40; i++) {
            var p = fixtures.create(1 + random.nextInt(5_000_000));
            processor.process(p.id());
            if (fixtures.status(p.id()) == PaymentStatus.SUCCESS && random.nextBoolean()) {
                operations.refund(p.publicId());
                refunds++;
            }
        }
        assertThat(refunds).isPositive();
        assertThat(ledger.imbalance()).isZero();
    }

    @Test
    void refundWritesReversingEntryAndKeepsOriginal() {
        var p = fixtures.create(7777);
        processor.process(p.id());
        var original = ledger.entriesFor(p.id());
        assertThat(original).hasSize(2);

        operations.refund(p.publicId());

        var after = ledger.entriesFor(p.id());
        assertThat(after).hasSize(4);
        assertThat(after.subList(0, 2)).isEqualTo(original); // same ids, same amounts, untouched
        var reversal = after.subList(2, 4);
        assertThat(reversal).allSatisfy(l -> assertThat(l.entryType()).isEqualTo(EntryType.REFUND));
        assertThat(LedgerService.balance(reversal)).isZero();
        assertThat(LedgerService.balance(after)).isZero();
        assertThat(fixtures.status(p.id())).isEqualTo(PaymentStatus.REFUNDED);

        // A second refund is refused by the state machine; the ledger is unchanged.
        assertThatThrownBy(() -> operations.refund(p.publicId())).isInstanceOf(IllegalTransitionException.class);
        assertThat(ledger.entriesFor(p.id())).hasSize(4);
    }

    @Test
    void ledgerRowsCannotBeUpdatedOrDeleted() {
        var p = fixtures.create(500);
        processor.process(p.id());
        assertThatThrownBy(() -> jdbc.update("UPDATE ledger_entries SET debit_minor = 1 WHERE payment_id = ?", p.id()))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM ledger_entries WHERE payment_id = ?", p.id()))
                .hasMessageContaining("append-only");
        assertThat(ledger.entriesFor(p.id())).hasSize(2);
    }
}
