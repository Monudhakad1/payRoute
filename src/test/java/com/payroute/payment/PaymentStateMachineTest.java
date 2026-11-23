package com.payroute.payment;

import com.payroute.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.payroute.payment.PaymentStatus.CREATED;
import static com.payroute.payment.PaymentStatus.FAILED;
import static com.payroute.payment.PaymentStatus.PENDING;
import static com.payroute.payment.PaymentStatus.PROCESSING;
import static com.payroute.payment.PaymentStatus.SUCCESS;
import static com.payroute.payment.TransitionReason.GATEWAY_DECLINED;
import static com.payroute.payment.TransitionReason.GATEWAY_OUTCOME_UNKNOWN;
import static com.payroute.payment.TransitionReason.GATEWAY_SUCCEEDED;
import static com.payroute.payment.TransitionReason.LATE_GATEWAY_CONFIRMATION;
import static com.payroute.payment.TransitionReason.PROCESSING_STARTED;
import static com.payroute.payment.TransitionReason.RESOLVED_SUCCEEDED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Phase 3: the state machine, through the one method that changes status. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PaymentStateMachineTest extends AbstractIntegrationTest {

    @Autowired
    PaymentFixtures fixtures;

    @Autowired
    PaymentRepository payments;

    @Autowired
    PaymentStateMachine stateMachine;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void createdToProcessingIsAllowed() {
        long id = fixtures.create(1000).id();
        fixtures.transition(id, PROCESSING, PROCESSING_STARTED);
        assertThat(fixtures.status(id)).isEqualTo(PROCESSING);
        assertThat(timeline(id)).containsExactly("null>CREATED", "CREATED>PROCESSING");
    }

    @Test
    void processingToSuccessIsAllowed() {
        long id = processing();
        fixtures.transition(id, SUCCESS, GATEWAY_SUCCEEDED);
        assertThat(fixtures.status(id)).isEqualTo(SUCCESS);
    }

    @Test
    void processingToFailedIsAllowed() {
        long id = processing();
        fixtures.transition(id, FAILED, GATEWAY_DECLINED);
        assertThat(fixtures.status(id)).isEqualTo(FAILED);
    }

    @Test
    void processingToPendingIsAllowed() {
        long id = processing();
        fixtures.transition(id, PENDING, GATEWAY_OUTCOME_UNKNOWN);
        assertThat(fixtures.status(id)).isEqualTo(PENDING);
    }

    @Test
    void successToFailedThrows() {
        long id = success();
        assertThatThrownBy(() -> fixtures.transition(id, FAILED, GATEWAY_DECLINED))
                .isInstanceOf(IllegalTransitionException.class)
                .hasMessageContaining("SUCCESS -> FAILED");
        assertThat(fixtures.status(id)).isEqualTo(SUCCESS);
    }

    @Test
    void successToProcessingThrows() {
        long id = success();
        assertThatThrownBy(() -> fixtures.transition(id, PROCESSING, PROCESSING_STARTED))
                .isInstanceOf(IllegalTransitionException.class);
        assertThat(fixtures.status(id)).isEqualTo(SUCCESS);
    }

    @Test
    void failedToSuccessAllowedOnlyWithGatewayConfirmation() {
        long id = processing();
        fixtures.transition(id, FAILED, GATEWAY_DECLINED);

        // Evidence of a charge, but not the late-confirmation path: still refused.
        assertThatThrownBy(() -> fixtures.transition(id, SUCCESS, RESOLVED_SUCCEEDED))
                .isInstanceOf(IllegalTransitionException.class);
        // No evidence at all: refused.
        assertThatThrownBy(() -> fixtures.transition(id, SUCCESS, GATEWAY_DECLINED))
                .isInstanceOf(IllegalTransitionException.class);
        assertThat(fixtures.status(id)).isEqualTo(FAILED);

        fixtures.transition(id, SUCCESS, LATE_GATEWAY_CONFIRMATION);
        assertThat(fixtures.status(id)).isEqualTo(SUCCESS);
    }

    @Test
    void successRequiresGatewayEvidence() {
        long id = processing();
        assertThatThrownBy(() -> fixtures.transition(id, SUCCESS, PROCESSING_STARTED))
                .isInstanceOf(IllegalTransitionException.class);
    }

    @Test
    void concurrentTransitionsOnSamePaymentOnlyOneWins() throws Exception {
        long id = processing();
        var bothLoaded = new CyclicBarrier(2);
        List<Future<PaymentStatus>> results = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (var target : List.of(SUCCESS, FAILED)) {
                var reason = target == SUCCESS ? GATEWAY_SUCCEEDED : GATEWAY_DECLINED;
                results.add(pool.submit(() -> tx.execute(s -> {
                    var payment = payments.findById(id).orElseThrow();
                    await(bothLoaded); // both hold the same version before either writes
                    stateMachine.transitionTo(payment, target, reason);
                    return target;
                })));
            }
            int wins = 0;
            int conflicts = 0;
            PaymentStatus winner = null;
            for (var f : results) {
                try {
                    winner = f.get(30, TimeUnit.SECONDS);
                    wins++;
                } catch (java.util.concurrent.ExecutionException e) {
                    assertThat(e.getCause()).isInstanceOf(OptimisticLockingFailureException.class);
                    conflicts++;
                }
            }
            assertThat(wins).isEqualTo(1);
            assertThat(conflicts).isEqualTo(1);
            assertThat(fixtures.status(id)).isEqualTo(winner);
            assertThat(timeline(id)).hasSize(3); // CREATED, PROCESSING, and exactly one terminal row
        }
    }

    @Test
    void illegalTransitionLeavesStatusUnchanged() {
        long id = success();
        int versionBefore = payments.findById(id).orElseThrow().getVersion();
        int rowsBefore = timeline(id).size();

        assertThatThrownBy(() -> fixtures.transition(id, CREATED, PROCESSING_STARTED))
                .isInstanceOf(IllegalTransitionException.class);

        var after = payments.findById(id).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(SUCCESS);
        assertThat(after.getVersion()).isEqualTo(versionBefore);
        assertThat(timeline(id)).hasSize(rowsBefore);
    }

    private long processing() {
        long id = fixtures.create(1000).id();
        fixtures.transition(id, PROCESSING, PROCESSING_STARTED);
        return id;
    }

    private long success() {
        long id = processing();
        fixtures.transition(id, SUCCESS, GATEWAY_SUCCEEDED);
        return id;
    }

    private List<String> timeline(long id) {
        return jdbc.queryForList("SELECT CONCAT(COALESCE(from_status,'null'), '>', to_status) FROM payment_transitions "
                + "WHERE payment_id = ? ORDER BY seq", String.class, id);
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
