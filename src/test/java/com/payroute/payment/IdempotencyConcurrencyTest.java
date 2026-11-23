package com.payroute.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payroute.AbstractIntegrationTest;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The most important test in the project.
 * Fifty identical requests with one idempotency key, released at the same instant,
 * must produce exactly one payment row and one public_id.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class IdempotencyConcurrencyTest extends AbstractIntegrationTest {

    private static final int REQUESTS = 50;

    private static final String BODY = """
            {"amount_minor": 425000, "currency": "INR", "order_id": "ord_99812"}
            """;

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    private final ObjectMapper json = new ObjectMapper();

    record Result(int status, String body) {}

    @Test
    void fiftyConcurrentRequestsSameKeyCreateOneRow() throws Exception {
        // Unique per run, so the count below sees only this test's rows.
        var idempotencyKey = "idem-" + UUID.randomUUID();

        // Rule 1 applies to test clients too: explicit connect and request timeouts.
        var client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/payments"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", idempotencyKey)
                .POST(HttpRequest.BodyPublishers.ofString(BODY))
                .build();

        var ready = new CountDownLatch(REQUESTS);   // every worker is parked at the gate
        var startGate = new CountDownLatch(1);      // opened once, releases all workers together
        var completed = new AtomicInteger();
        var futures = new ArrayList<Future<Result>>(REQUESTS);

        try (ExecutorService pool = Executors.newFixedThreadPool(REQUESTS)) {
            for (int i = 0; i < REQUESTS; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    startGate.await();
                    try {
                        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
                        return new Result(response.statusCode(), response.body());
                    } finally {
                        completed.incrementAndGet();
                    }
                }));
            }

            assertThat(ready.await(10, TimeUnit.SECONDS))
                    .as("all %d workers parked at the start gate", REQUESTS)
                    .isTrue();
            assertThat(completed.get())
                    .as("no request completed before the start gate opened")
                    .isZero();
            startGate.countDown();

            // Assertion 4: Future.get rethrows any exception a worker threw, failing the test.
            var results = new ArrayList<Result>(REQUESTS);
            for (var future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            assertThat(results).hasSize(REQUESTS);

            assertOutcome(idempotencyKey, results);
        }
    }

    private void assertOutcome(String idempotencyKey, List<Result> results) {
        var statuses = results.stream().map(Result::status).sorted().toList();
        var publicIds = results.stream().map(r -> publicIdOf(r.body())).collect(Collectors.toList());
        Set<String> distinctPublicIds = publicIds.stream().collect(Collectors.toSet());

        var softly = new SoftAssertions();

        // 1. Exactly one row for the key.
        Long rows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM payments WHERE idempotency_key = ?", Long.class, idempotencyKey);
        softly.assertThat(rows)
                .as("payment rows for the idempotency key (statuses: %s)", statuses)
                .isEqualTo(1L);

        // 2. All fifty responses carry the same, present public_id.
        softly.assertThat(publicIds)
                .as("public_id in every response")
                .doesNotContainNull();
        softly.assertThat(distinctPublicIds)
                .as("distinct public_ids across %d responses", REQUESTS)
                .hasSize(1);

        // 3. No server errors.
        softly.assertThat(statuses)
                .as("no 5xx responses")
                .allMatch(status -> status < 500);

        softly.assertAll();
    }

    /** Returns the response's public_id, or null if the body is not JSON or has none. */
    private String publicIdOf(String body) {
        try {
            JsonNode node = json.readTree(body).get("public_id");
            return node == null || node.isNull() ? null : node.asText();
        } catch (Exception notJson) {
            return null;
        }
    }
}
