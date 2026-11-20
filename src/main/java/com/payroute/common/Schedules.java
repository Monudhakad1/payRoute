package com.payroute.common;

import com.payroute.ledger.LedgerInvariantCheck;
import com.payroute.payment.PendingResolver;
import com.payroute.payment.RecoveryService;
import com.payroute.webhook.WebhookDispatcher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Every background job in one place. Disabled in tests ({@code payroute.scheduling.enabled=false})
 * so tests drive each job explicitly through its {@code runOnce()}.
 *
 * <p>Running two instances is safe: the resolver and dispatcher claim rows with SKIP LOCKED, the
 * recovery sweep's transitions are version-checked, and the ledger check is read-only.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "payroute.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class Schedules {

    private final PendingResolver resolver;
    private final RecoveryService recovery;
    private final WebhookDispatcher webhooks;
    private final LedgerInvariantCheck ledgerCheck;

    Schedules(PendingResolver resolver, RecoveryService recovery, WebhookDispatcher webhooks,
              LedgerInvariantCheck ledgerCheck) {
        this.resolver = resolver;
        this.recovery = recovery;
        this.webhooks = webhooks;
        this.ledgerCheck = ledgerCheck;
    }

    @Scheduled(fixedDelayString = "${payroute.resolver.interval:PT1S}")
    void resolvePending() {
        resolver.runOnce();
    }

    @Scheduled(fixedDelayString = "${payroute.recovery.interval:PT15S}")
    void recoverStuck() {
        recovery.runOnce();
    }

    @Scheduled(fixedDelayString = "${payroute.webhook.interval:PT1S}")
    void deliverWebhooks() {
        webhooks.runOnce();
    }

    @Scheduled(fixedDelayString = "${payroute.ledger.check-interval:PT30S}")
    void checkLedger() {
        ledgerCheck.runOnce();
    }
}
