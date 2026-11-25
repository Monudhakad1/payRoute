package com.payroute.gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;

/**
 * The boundary between the network and payment logic. Every HTTP and transport exception is
 * translated here into a {@link GatewayOutcome} or {@link StatusOutcome}; nothing from
 * java.net or Spring's HTTP client leaves this class.
 *
 * <p>The central distinction: did the request certainly not reach the gateway (safe to fail
 * over), or might it have been processed (unknown, must be resolved)?
 */
@Component
public class GatewayAdapter {

    private static final Logger log = LoggerFactory.getLogger(GatewayAdapter.class);

    private final Map<String, GatewayClient> clients;
    private final GatewayHealth health;

    public GatewayAdapter(Map<String, GatewayClient> gatewayClients, GatewayHealth health) {
        this.clients = gatewayClients;
        this.health = health;
    }

    /** A timed charge call: the outcome and how long it took. */
    public record Result(GatewayOutcome outcome, Duration elapsed) {
    }

    public Result charge(String gateway, ChargeRequest request) {
        var client = client(gateway);
        if (!health.tryAcquire(gateway)) {
            return new Result(new GatewayOutcome.Errored("circuit_open", true), Duration.ZERO);
        }
        long start = System.nanoTime();
        GatewayOutcome outcome;
        try {
            outcome = interpret(client.charge(request));
        } catch (RuntimeException e) {
            outcome = translate(e, client);
        }
        var elapsed = Duration.ofNanos(System.nanoTime() - start);
        health.record(gateway, outcome, elapsed);
        if (!(outcome instanceof GatewayOutcome.Succeeded)) {
            log.info("gateway={} reference={} outcome={} elapsed={}ms", gateway, request.reference(), outcome,
                    elapsed.toMillis());
        }
        return new Result(outcome, elapsed);
    }

    public StatusOutcome status(String gateway, String reference) {
        try {
            var wire = client(gateway).status(reference);
            if (wire == null) {
                return new StatusOutcome.NotFound();
            }
            return switch (interpret(wire)) {
                case GatewayOutcome.Succeeded s -> new StatusOutcome.Charged(s.gatewayTxnId());
                case GatewayOutcome.Declined d -> new StatusOutcome.NotCharged(d.code());
                case GatewayOutcome.TimedOut t -> new StatusOutcome.Unavailable("timeout");
                case GatewayOutcome.Errored e -> new StatusOutcome.Unavailable(e.reason());
            };
        } catch (RuntimeException e) {
            return new StatusOutcome.Unavailable(e.getClass().getSimpleName());
        }
    }

    static GatewayOutcome interpret(GatewayWireResponse wire) {
        if ("SUCCEEDED".equals(wire.status())) {
            if (wire.gatewayTxnId() == null || wire.gatewayTxnId().isBlank()) {
                // A success we cannot reconcile is not a success we can book.
                return new GatewayOutcome.Errored("success_without_txn_id", false);
            }
            return new GatewayOutcome.Succeeded(wire.gatewayTxnId());
        }
        if ("DECLINED".equals(wire.status())) {
            String code = wire.declineCode() == null ? "unspecified" : wire.declineCode();
            return new GatewayOutcome.Declined(code, DeclineCodes.isRetryable(code));
        }
        return new GatewayOutcome.Errored("unrecognised_status", false);
    }

    private GatewayOutcome translate(RuntimeException e, GatewayClient client) {
        if (e instanceof MalformedGatewayResponseException) {
            return new GatewayOutcome.Errored("malformed_response", false);
        }
        if (e instanceof HttpServerErrorException s) {
            // The gateway may have processed the charge before failing: unknown.
            return new GatewayOutcome.Errored("http_" + s.getStatusCode().value(), false);
        }
        if (e instanceof HttpClientErrorException c) {
            int code = c.getStatusCode().value();
            // 4xx means the request was rejected before processing, except 408 (timed out).
            return new GatewayOutcome.Errored("http_" + code, code != 408);
        }
        if (e instanceof ResourceAccessException) {
            return translateIo(e, client);
        }
        if (e instanceof RestClientException) {
            return new GatewayOutcome.Errored("client_error", false);
        }
        log.error("Unexpected exception from gateway {}", client.name(), e);
        return new GatewayOutcome.Errored("unexpected_" + e.getClass().getSimpleName(), false);
    }

    private static GatewayOutcome translateIo(RuntimeException e, GatewayClient client) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            // Order matters: HttpConnectTimeoutException is a subclass of HttpTimeoutException.
            if (t instanceof HttpConnectTimeoutException) {
                return new GatewayOutcome.Errored("connect_timeout", true);
            }
            if (t instanceof ConnectException || t instanceof UnknownHostException
                    || t instanceof NoRouteToHostException) {
                return new GatewayOutcome.Errored("connection_refused", true);
            }
            // Spring's JDK client reports its read timeout as IOException(cause: TimeoutException).
            if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException
                    || t instanceof java.util.concurrent.TimeoutException) {
                Duration after = client instanceof RestGatewayClient r ? r.readTimeout() : Duration.ZERO;
                return new GatewayOutcome.TimedOut(after);
            }
        }
        if (e.getCause() instanceof IOException) {
            // Connection reset or closed mid-exchange: the request may have been processed.
            return new GatewayOutcome.Errored("io_error", false);
        }
        return new GatewayOutcome.Errored("transport_error", false);
    }

    private GatewayClient client(String gateway) {
        var client = clients.get(gateway);
        if (client == null) {
            throw new IllegalArgumentException("unknown gateway " + gateway);
        }
        return client;
    }
}
