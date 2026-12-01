package com.payroute.support;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/** A merchant webhook endpoint that records every delivery and answers as scripted. */
public final class MerchantStub {

    public record Received(String eventId, String signature, String body) {
    }

    private final HttpServer server;
    private final List<Received> received = new CopyOnWriteArrayList<>();
    /** Maps (event id, 1-based delivery number for that event) to the HTTP status to answer with. */
    private volatile java.util.function.BiFunction<String, Integer, Integer> answer = (e, n) -> 200;

    private MerchantStub(HttpServer server) {
        this.server = server;
    }

    public static MerchantStub start() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            var stub = new MerchantStub(server);
            server.createContext("/webhooks", exchange -> {
                try (exchange) {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    stub.received.add(new Received(exchange.getRequestHeaders().getFirst("X-PayRoute-Event-Id"),
                            exchange.getRequestHeaders().getFirst("X-PayRoute-Signature"), body));
                    String eventId = exchange.getRequestHeaders().getFirst("X-PayRoute-Event-Id");
                    int nth = stub.receivedFor(eventId == null ? "" : eventId).size();
                    int status = stub.answer.apply(eventId, nth);
                    exchange.sendResponseHeaders(status, -1);
                }
            });
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.start();
            return stub;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/webhooks";
    }

    public void answer(java.util.function.BiFunction<String, Integer, Integer> answer) {
        this.answer = answer;
    }

    public List<Received> received() {
        return List.copyOf(received);
    }

    public List<Received> receivedFor(String eventId) {
        return received.stream().filter(r -> eventId.equals(r.eventId())).toList();
    }

    public void reset() {
        received.clear();
        answer = (e, n) -> 200;
    }
}
