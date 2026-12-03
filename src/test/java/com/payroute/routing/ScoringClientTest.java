package com.payroute.routing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

/** Phase 12: the model is optional; a slow or dead scorer costs at most its budget. */
class ScoringClientTest {

    private HttpServer server;
    private volatile long delayMs;

    private final List<Candidate> candidates = List.of(
            new Candidate("gw_a", 1, new SegmentStats(90, 10)), new Candidate("gw_b", 1, SegmentStats.EMPTY));
    private final DecisionContext ctx = new DecisionContext("HDFC", "card", "MID", Instant.parse("2026-01-01T05:00:00Z"));

    private URI start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/score", exchange -> {
            try (exchange) {
                Thread.sleep(delayMs);
                byte[] body = "{\"probabilities\":[0.9,0.4],\"model_version\":\"t\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void answersWithinBudget() throws Exception {
        var client = new ScoringClient(start(), Duration.ofMillis(500), new ObjectMapper());
        assertThat(client.predict(candidates, ctx)).containsEntry("gw_a", 0.9).containsEntry("gw_b", 0.4);
    }

    @Test
    void slowScorerIsIgnoredWithinItsBudget() throws Exception {
        delayMs = 400;
        var client = new ScoringClient(start(), Duration.ofMillis(50), new ObjectMapper());
        long t0 = System.nanoTime();
        var result = client.predict(candidates, ctx);
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000;
        assertThat(result).isEmpty();
        assertThat(elapsedMs).isLessThan(250);
    }

    @Test
    void deadScorerFallsBackToPlainThompson() {
        var client = new ScoringClient(URI.create("http://127.0.0.1:1"), Duration.ofMillis(50), new ObjectMapper());
        var algorithm = new ModelPriorThompsonAlgorithm(0.15, client, 20);
        for (int i = 0; i < 30; i++) {
            assertThat(algorithm.choose(candidates, ctx, new java.util.Random(i))).isIn("gw_a", "gw_b");
        }
        assertThat(client.breakerState()).isEqualTo("OPEN"); // stops paying even the 50ms
    }
}
