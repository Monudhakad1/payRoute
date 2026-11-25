package com.payroute.mock;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A payment gateway imitation. Run it three times (gw_a, gw_b, gw_c on 9001-9003).
 *
 * <p>Per charge, in this order: a timeout (charge is recorded per the success rate, then the
 * response hangs past any sane read timeout), a 503 (nothing recorded), a malformed body (charge
 * recorded, garbage returned), a lie (charge recorded, "declined" returned), otherwise a normal
 * success or decline.
 *
 * <p>The lie, and the charge-then-timeout, are what a real sandbox will not do for you: in a
 * sandbox the answer you get matches what happened. Here the status API ({@code GET
 * /charges/{reference}}) and the optional late callback tell the truth, and the response may not.
 *
 * <p>Idempotent per reference: a repeated charge returns the stored answer and charges nothing.
 * Behaviour changes at runtime with {@code PUT /admin/config}, which is what chaos.sh uses.
 */
@SpringBootApplication
@EnableConfigurationProperties(MockGateway.Config.class)
@RestController
public class MockGateway {

    public static void main(String[] args) {
        SpringApplication.run(MockGateway.class, args);
    }

    @ConfigurationProperties("gateway")
    public static class Config {
        public String name = "gw_a";
        public double successRate = 0.95;
        public double timeoutRate;
        public double errorRate;
        public double malformedRate;
        public double lieRate;
        public long latencyMs = 120;
        public long jitterMs = 80;
        public long hangMs = 15_000;
        public String callbackUrl = "";
        public String callbackSecret = "dev-callback-secret";
        public long callbackDelayMs = 5_000;

        public void setName(String v) { name = v; }
        public void setSuccessRate(double v) { successRate = v; }
        public void setTimeoutRate(double v) { timeoutRate = v; }
        public void setErrorRate(double v) { errorRate = v; }
        public void setMalformedRate(double v) { malformedRate = v; }
        public void setLieRate(double v) { lieRate = v; }
        public void setLatencyMs(long v) { latencyMs = v; }
        public void setJitterMs(long v) { jitterMs = v; }
        public void setHangMs(long v) { hangMs = v; }
        public void setCallbackUrl(String v) { callbackUrl = v; }
        public void setCallbackSecret(String v) { callbackSecret = v; }
        public void setCallbackDelayMs(long v) { callbackDelayMs = v; }
    }

    /** What the gateway really did with a reference, and what it answered. */
    record Charge(String reference, String truth, String gatewayTxnId, String declineCode, int httpStatus,
                  String answer, Instant at) {
    }

    public record ChargeRequest(String reference, long amountMinor, String currency, String bank,
                                String paymentMethod) {
    }

    /** Partial update of the behaviour; null fields are left unchanged. */
    public record ConfigUpdate(Double successRate, Double timeoutRate, Double errorRate, Double malformedRate,
                               Double lieRate, Long latencyMs, Long jitterMs, Long hangMs) {
    }

    private final Config config;
    private final Map<String, Charge> charges = new ConcurrentHashMap<>();
    private final AtomicLong received = new AtomicLong();
    private final HttpClient callbackClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2)).executor(Executors.newVirtualThreadPerTaskExecutor()).build();
    private final java.util.concurrent.ScheduledExecutorService callbacks =
            Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());

    public MockGateway(Config config) {
        this.config = config;
    }

    @PostMapping(value = "/charges", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> charge(@RequestBody ChargeRequest request) throws InterruptedException {
        received.incrementAndGet();
        if (request.reference() == null || request.reference().isBlank() || request.amountMinor() <= 0) {
            return ResponseEntity.badRequest().body("{\"error\":\"invalid_request\"}");
        }
        var existing = charges.get(request.reference());
        if (existing != null) {
            return ResponseEntity.status(existing.httpStatus()).body(existing.answer());
        }

        var random = ThreadLocalRandom.current();
        Thread.sleep(Math.max(0, config.latencyMs + (config.jitterMs > 0 ? random.nextLong(config.jitterMs) : 0)));
        boolean wouldSucceed = random.nextDouble() < config.successRate;
        double r = random.nextDouble();

        if (r < config.timeoutRate) {
            // Processed, but the answer never arrives in time: the caller must ask later.
            var charge = record(request.reference(), wouldSucceed ? "SUCCEEDED" : "DECLINED",
                    wouldSucceed ? null : "do_not_honor", 200);
            if (wouldSucceed) {
                scheduleCallback(charge);
            }
            Thread.sleep(config.hangMs);
            return ResponseEntity.ok(charge.answer());
        }
        r -= config.timeoutRate;
        if (r < config.errorRate) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("{\"error\":\"unavailable\"}");
        }
        r -= config.errorRate;
        if (r < config.malformedRate) {
            var charge = record(request.reference(), "SUCCEEDED", null, 200);
            charges.put(request.reference(), new Charge(charge.reference(), charge.truth(), charge.gatewayTxnId(),
                    null, 200, "{\"status\": \"SUCC", charge.at()));
            scheduleCallback(charge);
            return ResponseEntity.ok("{\"status\": \"SUCC");
        }
        r -= config.malformedRate;
        if (r < config.lieRate) {
            var truth = record(request.reference(), "SUCCEEDED", null, 200);
            String lie = json(request.reference(), null, "DECLINED", "gateway_unavailable");
            charges.put(request.reference(), new Charge(truth.reference(), truth.truth(), truth.gatewayTxnId(), null,
                    200, lie, truth.at()));
            scheduleCallback(truth);
            return ResponseEntity.ok(lie);
        }
        if (wouldSucceed) {
            return ResponseEntity.ok(record(request.reference(), "SUCCEEDED", null, 200).answer());
        }
        String code = random.nextDouble() < 0.6 ? "gateway_unavailable" : "insufficient_funds";
        return ResponseEntity.ok(record(request.reference(), "DECLINED", code, 200).answer());
    }

    /** The truth about a reference. 404 means the charge request never arrived. */
    @GetMapping(value = "/charges/{reference}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> status(@PathVariable String reference) {
        var charge = charges.get(reference);
        if (charge == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("{\"error\":\"not_found\"}");
        }
        return ResponseEntity.ok(json(reference, charge.gatewayTxnId(), charge.truth(), charge.declineCode()));
    }

    @GetMapping("/admin/config")
    public Config config() {
        return config;
    }

    @PutMapping("/admin/config")
    public Config update(@RequestBody ConfigUpdate u) {
        if (u.successRate() != null) config.successRate = u.successRate();
        if (u.timeoutRate() != null) config.timeoutRate = u.timeoutRate();
        if (u.errorRate() != null) config.errorRate = u.errorRate();
        if (u.malformedRate() != null) config.malformedRate = u.malformedRate();
        if (u.lieRate() != null) config.lieRate = u.lieRate();
        if (u.latencyMs() != null) config.latencyMs = u.latencyMs();
        if (u.jitterMs() != null) config.jitterMs = u.jitterMs();
        if (u.hangMs() != null) config.hangMs = u.hangMs();
        return config;
    }

    @GetMapping("/admin/stats")
    public Map<String, Object> stats() {
        long charged = charges.values().stream().filter(c -> c.truth().equals("SUCCEEDED")).count();
        return Map.of("gateway", config.name, "requests", received.get(), "references", charges.size(),
                "charged", charged);
    }

    private Charge record(String reference, String truth, String declineCode, int httpStatus) {
        String txn = truth.equals("SUCCEEDED") ? config.name + "_txn_" + UUID.randomUUID() : null;
        var charge = new Charge(reference, truth, txn, declineCode, httpStatus,
                json(reference, txn, truth, declineCode), Instant.now());
        var previous = charges.putIfAbsent(reference, charge);
        return previous != null ? previous : charge;
    }

    /** The gateway's own late notification, as real gateways send for asynchronous outcomes. */
    private void scheduleCallback(Charge charge) {
        if (config.callbackUrl == null || config.callbackUrl.isBlank() || !charge.truth().equals("SUCCEEDED")) {
            return;
        }
        callbacks.schedule(() -> {
            var body = "{\"reference\":\"" + charge.reference() + "\",\"status\":\"SUCCEEDED\",\"gateway_txn_id\":\""
                    + charge.gatewayTxnId() + "\"}";
            var request = HttpRequest.newBuilder(URI.create(config.callbackUrl + "/" + config.name))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .header("X-Gateway-Secret", config.callbackSecret)
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            callbackClient.sendAsync(request, HttpResponse.BodyHandlers.discarding());
        }, config.callbackDelayMs, TimeUnit.MILLISECONDS);
    }

    private static String json(String reference, String txn, String status, String declineCode) {
        return "{\"reference\":\"" + reference + "\""
                + (txn == null ? "" : ",\"gateway_txn_id\":\"" + txn + "\"")
                + ",\"status\":\"" + status + "\""
                + (declineCode == null ? "" : ",\"decline_code\":\"" + declineCode + "\"")
                + "}";
    }
}
