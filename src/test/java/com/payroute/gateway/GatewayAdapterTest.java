package com.payroute.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.payroute.support.StubGateway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.ServerSocket;
import java.net.URI;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 5: translation of real network behaviour into outcomes. No Spring, no mocks: a real
 * HTTP server on a real socket, so timeouts and refusals are genuine.
 */
class GatewayAdapterTest {

    private static final ObjectMapper JSON = new ObjectMapper()
            .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);

    private final StubGateway stub = StubGateway.start("gw_t");

    @AfterEach
    void reset() {
        stub.reset();
    }

    @Test
    void successfulGatewayResponseMapsToSucceeded() {
        var outcome = adapterFor(stub.baseUrl(), Duration.ofSeconds(2)).charge("gw_t", charge("r1")).outcome();
        assertThat(outcome).isInstanceOf(GatewayOutcome.Succeeded.class);
        assertThat(((GatewayOutcome.Succeeded) outcome).gatewayTxnId()).isEqualTo(stub.txnIdFor("r1"));
    }

    @Test
    void declinedResponseMapsToDeclinedWithCode() {
        stub.behave(ref -> StubGateway.decline(ref, ref.equals("hard") ? "insufficient_funds" : "gateway_unavailable"));
        var adapter = adapterFor(stub.baseUrl(), Duration.ofSeconds(2));

        assertThat(adapter.charge("gw_t", charge("hard")).outcome())
                .isEqualTo(new GatewayOutcome.Declined("insufficient_funds", false));
        assertThat(adapter.charge("gw_t", charge("soft")).outcome())
                .isEqualTo(new GatewayOutcome.Declined("gateway_unavailable", true));
    }

    @Test
    void readTimeoutMapsToTimedOutNotFailed() {
        stub.behave(ref -> StubGateway.chargeThenHang(ref, 1500));
        var result = adapterFor(stub.baseUrl(), Duration.ofMillis(300)).charge("gw_t", charge("slow"));

        assertThat(result.outcome()).isInstanceOf(GatewayOutcome.TimedOut.class);
        assertThat(result.elapsed()).isLessThan(Duration.ofMillis(1200));
        // The gateway did charge: this is exactly why a timeout must never be read as a failure.
        assertThat(stub.txnIdFor("slow")).isNotNull();
    }

    @Test
    void connectionRefusedMapsToErrored() throws Exception {
        int closedPort;
        try (var socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        var outcome = adapterFor("http://127.0.0.1:" + closedPort, Duration.ofSeconds(2))
                .charge("gw_t", charge("r2")).outcome();
        assertThat(outcome).isEqualTo(new GatewayOutcome.Errored("connection_refused", true));
    }

    @Test
    void malformedBodyMapsToErroredNotSucceeded() {
        var adapter = adapterFor(stub.baseUrl(), Duration.ofSeconds(2));
        var bodies = Map.of(
                "garbage", "{\"status\": \"SUCC",
                "empty", "",
                "no_txn", "{\"reference\":\"no_txn\",\"status\":\"SUCCEEDED\"}",
                "odd_status", "{\"reference\":\"odd_status\",\"status\":\"MAYBE\"}");
        stub.behave(ref -> StubGateway.raw(200, bodies.get(ref), StubGateway.Recorded.CHARGED));

        for (var ref : bodies.keySet()) {
            var outcome = adapter.charge("gw_t", charge(ref)).outcome();
            assertThat(outcome).as(ref).isInstanceOf(GatewayOutcome.Errored.class);
            // The gateway may have charged: never "certainly not made".
            assertThat(((GatewayOutcome.Errored) outcome).chargeCertainlyNotMade()).as(ref).isFalse();
        }
    }

    @Test
    void serverErrorIsUnknownNotCertainFailure() {
        stub.behave(ref -> StubGateway.raw(503, "", StubGateway.Recorded.NOTHING));
        var outcome = adapterFor(stub.baseUrl(), Duration.ofSeconds(2)).charge("gw_t", charge("r3")).outcome();
        assertThat(outcome).isEqualTo(new GatewayOutcome.Errored("http_503", false));
    }

    @Test
    void adapterAppliesConfiguredTimeouts() {
        stub.behave(ref -> StubGateway.chargeThenHang(ref, 600));

        var tight = adapterFor(stub.baseUrl(), Duration.ofMillis(250)).charge("gw_t", charge("t1"));
        assertThat(tight.outcome()).isEqualTo(new GatewayOutcome.TimedOut(Duration.ofMillis(250)));

        var generous = adapterFor(stub.baseUrl(), Duration.ofSeconds(3)).charge("gw_t", charge("t2"));
        assertThat(generous.outcome()).isInstanceOf(GatewayOutcome.Succeeded.class);
        assertThat(generous.elapsed()).isGreaterThanOrEqualTo(Duration.ofMillis(550));

        // And the client really carries the configured values.
        var client = new RestGatewayClient("gw_t", config(stub.baseUrl(), Duration.ofMillis(1234)), JSON);
        assertThat(client.readTimeout()).isEqualTo(Duration.ofMillis(1234));
        assertThat(client.connectTimeout()).isEqualTo(Duration.ofMillis(400));
    }

    @Test
    void statusApiDistinguishesChargedDeclinedAndUnknownReference() {
        stub.behave(ref -> ref.equals("lie") ? StubGateway.lieDeclined(ref) : StubGateway.succeed(ref));
        var adapter = adapterFor(stub.baseUrl(), Duration.ofSeconds(2));
        adapter.charge("gw_t", charge("lie"));

        assertThat(adapter.status("gw_t", "lie")).isInstanceOf(StatusOutcome.Charged.class);
        assertThat(adapter.status("gw_t", "never-sent")).isEqualTo(new StatusOutcome.NotFound());
    }

    private static GatewayAdapter adapterFor(String baseUrl, Duration readTimeout) {
        var cfg = config(baseUrl, readTimeout);
        var props = new GatewayProperties(Map.of("gw_t", cfg), breaker());
        var client = new RestGatewayClient("gw_t", cfg, JSON);
        return new GatewayAdapter(Map.of("gw_t", client), new GatewayHealth(props));
    }

    static GatewayProperties.Gateway config(String baseUrl, Duration readTimeout) {
        return new GatewayProperties.Gateway(URI.create(baseUrl), Duration.ofMillis(400), readTimeout, 200, 1);
    }

    static GatewayProperties.Breaker breaker() {
        return new GatewayProperties.Breaker(50, 80, Duration.ofSeconds(5), 20, 10, Duration.ofMillis(100), 3);
    }

    private static ChargeRequest charge(String reference) {
        return new ChargeRequest(reference, 1000, "INR", "HDFC", "card");
    }
}
