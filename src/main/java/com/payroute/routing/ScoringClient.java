package com.payroute.routing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Calls the learned scorer (ml-scorer, FastAPI) once per decision with every candidate. A hard
 * 50ms budget and its own circuit breaker: on timeout, error or an open breaker the answer is an
 * empty map and routing continues with plain Thompson sampling.
 */
public class ScoringClient implements SuccessPredictor {

    private static final Logger log = LoggerFactory.getLogger(ScoringClient.class);

    private final URI endpoint;
    private final Duration timeout;
    private final HttpClient http;
    private final ObjectMapper json;
    private final CircuitBreaker breaker;

    public ScoringClient(URI baseUrl, Duration timeout, ObjectMapper json) {
        this.endpoint = baseUrl.resolve("/score");
        this.timeout = timeout;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).version(HttpClient.Version.HTTP_1_1).build();
        this.breaker = CircuitBreaker.of("scorer", CircuitBreakerConfig.custom()
                .slidingWindowSize(50).minimumNumberOfCalls(20).failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(30)).build());
    }

    @Override
    public Map<String, Double> predict(List<Candidate> candidates, DecisionContext ctx) {
        if (!breaker.tryAcquirePermission()) {
            return Map.of();
        }
        long start = System.nanoTime();
        try {
            int hour = ctx.now().atZone(ZoneOffset.UTC).getHour();
            var items = new ArrayList<Map<String, Object>>();
            for (var c : candidates) {
                var item = new LinkedHashMap<String, Object>();
                item.put("gateway", c.gateway());
                item.put("bank", ctx.bank());
                item.put("method", ctx.paymentMethod());
                item.put("amount_band", ctx.amountBand());
                item.put("hour_of_day", hour);
                item.put("recent_success_rate", c.stats().smoothedRate());
                items.add(item);
            }
            var request = HttpRequest.newBuilder(endpoint)
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("items", items))))
                    .build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("scorer answered " + response.statusCode());
            }
            JsonNode probabilities = json.readTree(response.body()).get("probabilities");
            var out = new HashMap<String, Double>();
            for (int i = 0; i < candidates.size() && probabilities != null && i < probabilities.size(); i++) {
                out.put(candidates.get(i).gateway(), probabilities.get(i).asDouble());
            }
            breaker.onSuccess(System.nanoTime() - start, java.util.concurrent.TimeUnit.NANOSECONDS);
            return out;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            breaker.onError(System.nanoTime() - start, java.util.concurrent.TimeUnit.NANOSECONDS, e);
            return Map.of();
        } catch (Exception e) {
            breaker.onError(System.nanoTime() - start, java.util.concurrent.TimeUnit.NANOSECONDS, e);
            log.debug("Scorer unavailable, routing without the model: {}", e.toString());
            return Map.of();
        }
    }

    public String breakerState() {
        return breaker.getState().name();
    }
}
