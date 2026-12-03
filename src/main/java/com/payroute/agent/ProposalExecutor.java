package com.payroute.agent;

import com.payroute.gateway.GatewayHealth;
import com.payroute.payment.PaymentOperations;
import org.springframework.stereotype.Component;

/**
 * The single place where an agent proposal turns into an effect, and only ever called from
 * {@link AgentProposals#approve} after a human approved it. Each action delegates to the same
 * deterministic code path an operator would use; nothing here is new money logic.
 */
@Component
public class ProposalExecutor {

    private final GatewayHealth health;
    private final PaymentOperations operations;

    public ProposalExecutor(GatewayHealth health, PaymentOperations operations) {
        this.health = health;
        this.operations = operations;
    }

    String execute(ProposalAction action, String target) {
        return switch (action) {
            case PAUSE_GATEWAY -> {
                health.forceOpen(target);
                yield target + " circuit forced open; routing excludes it until resumed";
            }
            case RESUME_GATEWAY -> {
                health.resume(target);
                yield target + " returned to circuit-breaker control";
            }
            case POLL_PAYMENT -> {
                operations.pollNow(target);
                yield target + " scheduled for a gateway status poll at the next resolver sweep";
            }
            case MARK_FOR_REVIEW -> {
                operations.markForReview(target, "approved agent proposal");
                yield target + " moved to MANUAL_REVIEW";
            }
        };
    }
}
