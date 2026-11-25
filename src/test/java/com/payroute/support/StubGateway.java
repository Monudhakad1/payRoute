package com.payroute.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * A real HTTP gateway on a real socket, scripted per test. Timeouts and connection failures are
 * genuine network behaviour, not mocks.
 *
 * <p>The behaviour function maps a charge reference to a reply. The status endpoint answers from
 * what the gateway "really" did, which may differ from what it told the caller.
 */
public final class StubGateway {

    /** What the gateway does with one charge. {@code recorded} is the truth the status API reports. */
    public record Reply(int httpStatus, String body, long delayMs, Recorded recorded) {
    }

    public enum Recorded { CHARGED, DECLINED, NOTHING }

    private final String name;
    private final HttpServer server;
    private final Map<String, String> truth = new ConcurrentHashMap<>();
    private final Map<String, String> txnIds = new ConcurrentHashMap<>();
    private final AtomicInteger charges = new AtomicInteger();
    private final AtomicInteger statusCalls = new AtomicInteger();
    private volatile Function<String, Reply> behaviour = StubGateway::succeed;
    private volatile Function<String, Integer> statusOverride = ref -> null;

    private StubGateway(String name, HttpServer server) {
        this.name = name;
        this.server = server;
    }

    public static StubGateway start(String name) {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            var stub = new StubGateway(name, server);
            server.createContext("/charges", stub::handle);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.start();
            return stub;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public String name() {
        return name;
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void behave(Function<String, Reply> behaviour) {
        this.behaviour = behaviour;
    }

    /** Force the status endpoint to answer with this HTTP status (e.g. 503), or null for normal. */
    public void statusOverride(Function<String, Integer> override) {
        this.statusOverride = override;
    }

    public void reset() {
        behaviour = StubGateway::succeed;
        statusOverride = ref -> null;
        truth.clear();
        txnIds.clear();
        charges.set(0);
        statusCalls.set(0);
    }

    public int chargeCount() {
        return charges.get();
    }

    public int statusCallCount() {
        return statusCalls.get();
    }

    public String txnIdFor(String reference) {
        return txnIds.get(reference);
    }

    // ---- canned behaviours ------------------------------------------------------------------

    public static Reply succeed(String reference) {
        String txn = "txn_" + UUID.randomUUID();
        return new Reply(200, json(reference, txn, "SUCCEEDED", null), 0, Recorded.CHARGED);
    }

    public static Reply decline(String reference, String code) {
        return new Reply(200, json(reference, null, "DECLINED", code), 0, Recorded.DECLINED);
    }

    /** Charges, then answers too late for the caller's read timeout. */
    public static Reply chargeThenHang(String reference, long delayMs) {
        var ok = succeed(reference);
        return new Reply(200, ok.body(), delayMs, Recorded.CHARGED);
    }

    /** Says DECLINED but actually charged: the lie a real sandbox will never tell you. */
    public static Reply lieDeclined(String reference) {
        return new Reply(200, json(reference, null, "DECLINED", "gateway_unavailable"), 0, Recorded.CHARGED);
    }

    public static Reply raw(int status, String body, Recorded recorded) {
        return new Reply(status, body, 0, recorded);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            if ("POST".equals(exchange.getRequestMethod()) && path.equals("/charges")) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String reference = extract(body, "reference");
                charges.incrementAndGet();
                var reply = behaviour.apply(reference);
                switch (reply.recorded()) {
                    case CHARGED -> {
                        truth.put(reference, "SUCCEEDED");
                        txnIds.put(reference, extractOr(reply.body(), "gateway_txn_id", "txn_" + UUID.randomUUID()));
                    }
                    case DECLINED -> truth.put(reference, "DECLINED");
                    case NOTHING -> { }
                }
                if (reply.delayMs() > 0) {
                    try {
                        Thread.sleep(reply.delayMs());
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                send(exchange, reply.httpStatus(), reply.body());
            } else if ("GET".equals(exchange.getRequestMethod()) && path.startsWith("/charges/")) {
                statusCalls.incrementAndGet();
                String reference = path.substring("/charges/".length());
                Integer forced = statusOverride.apply(reference);
                if (forced != null) {
                    send(exchange, forced, "");
                    return;
                }
                String status = truth.get(reference);
                if (status == null) {
                    send(exchange, 404, "{\"error\":\"not_found\"}");
                } else if (status.equals("SUCCEEDED")) {
                    send(exchange, 200, json(reference, txnIds.get(reference), "SUCCEEDED", null));
                } else {
                    send(exchange, 200, json(reference, null, "DECLINED", "do_not_honor"));
                }
            } else {
                send(exchange, 404, "");
            }
        } catch (IOException ignored) {
            // the client gave up (read timeout); that is the point of some tests
        }
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            exchange.getResponseBody().write(bytes);
        }
    }

    public static String json(String reference, String txn, String status, String declineCode) {
        return "{\"reference\":\"" + reference + "\""
                + (txn == null ? "" : ",\"gateway_txn_id\":\"" + txn + "\"")
                + ",\"status\":\"" + status + "\""
                + (declineCode == null ? "" : ",\"decline_code\":\"" + declineCode + "\"")
                + "}";
    }

    private static String extract(String json, String field) {
        return extractOr(json, field, null);
    }

    private static String extractOr(String json, String field, String fallback) {
        var m = java.util.regex.Pattern.compile("\"" + field + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        return m.find() ? m.group(1) : fallback;
    }
}
