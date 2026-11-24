package com.payroute.payment;

import com.payroute.ledger.LedgerService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

/**
 * Rule 3, proved: the ledger write fails after the SUCCESS transition has been flushed, and the
 * transition rolls back with it. Separate class because the spy changes the Spring context.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LedgerRollbackTest extends AbstractFlowTest {

    @SpyBean
    LedgerService spiedLedger;

    @Test
    void ledgerWriteRollsBackWithFailedStateChange() {
        // Stub the unwrapped spy: calling through the MANDATORY-transaction proxy outside a
        // transaction would fail before Mockito ever saw the call.
        doThrow(new IllegalStateException("disk full"))
                .when(org.springframework.test.util.AopTestUtils.<LedgerService>getUltimateTargetObject(spiedLedger))
                .recordSettlement(anyLong(), anyString(), anyLong());
        var p = fixtures.create(2500);

        assertThatThrownBy(() -> processor.process(p.id())).hasMessageContaining("disk full");

        assertThat(fixtures.status(p.id())).isEqualTo(PaymentStatus.PROCESSING); // SUCCESS rolled back
        assertThat(ledgerLegs(p.id())).isZero();
        var t = timeline(p);
        assertThat(t.transitions()).extracting(PaymentTimeline.Transition::to)
                .containsExactly("CREATED", "PROCESSING");
        // The gateway did charge; the attempt still says INITIATED, so recovery will ask the gateway.
        assertThat(t.attempts()).singleElement()
                .satisfies(a -> assertThat(a.status()).isEqualTo("INITIATED"));
    }
}
