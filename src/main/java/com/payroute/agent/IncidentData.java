package com.payroute.agent;

import java.util.List;
import java.util.Optional;

/**
 * The agent's only window on the system. Read-only by construction: every method is a query
 * returning immutable records, and the production implementation runs each one in a read-only
 * transaction, so MySQL itself rejects a write. There is deliberately no method here that
 * returns void, takes an entity, or hands out a service.
 */
public interface IncidentData {

    List<String> gateways();

    AgentViews.GatewayMetrics gatewayMetrics(String gateway, String window);

    List<AgentViews.FailedPayment> failedPayments(AgentViews.FailedPaymentFilter filter);

    Optional<AgentViews.Timeline> paymentTimeline(String paymentId);

    List<AgentViews.BreakerStatus> circuitBreakers();

    List<AgentViews.LedgerLine> ledgerEntries(String paymentId);
}
