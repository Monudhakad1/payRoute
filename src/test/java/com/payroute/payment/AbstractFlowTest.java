package com.payroute.payment;

import com.payroute.AbstractIntegrationTest;
import com.payroute.gateway.GatewayHealth;
import com.payroute.ledger.LedgerService;
import com.payroute.support.StubGateway;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

/** End-to-end payment flows against the stub gateways. Resets gateways and breakers per test. */
abstract class AbstractFlowTest extends AbstractIntegrationTest {

    @Autowired
    PaymentFixtures fixtures;

    @Autowired
    PaymentProcessor processor;

    @Autowired
    PendingResolver resolver;

    @Autowired
    PaymentQueries queries;

    @Autowired
    LedgerService ledger;

    @Autowired
    GatewayHealth health;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void resetWorld() {
        for (var gw : List.of(GW_A, GW_B, GW_C)) {
            gw.reset();
            health.reset(gw.name());
        }
        MERCHANT.reset();
    }

    static void allGateways(java.util.function.Function<String, StubGateway.Reply> behaviour) {
        GW_A.behave(behaviour);
        GW_B.behave(behaviour);
        GW_C.behave(behaviour);
    }

    static StubGateway stub(String name) {
        return switch (name) {
            case "gw_a" -> GW_A;
            case "gw_b" -> GW_B;
            case "gw_c" -> GW_C;
            default -> throw new IllegalArgumentException(name);
        };
    }

    int totalCharges() {
        return GW_A.chargeCount() + GW_B.chargeCount() + GW_C.chargeCount();
    }

    PaymentTimeline timeline(PaymentView p) {
        return queries.timeline(p.publicId()).orElseThrow();
    }

    long ledgerLegs(long paymentId) {
        return ledger.countFor(paymentId);
    }
}
