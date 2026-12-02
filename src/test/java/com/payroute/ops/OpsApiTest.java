package com.payroute.ops;

import com.jayway.jsonpath.JsonPath;
import com.payroute.AbstractIntegrationTest;
import com.payroute.payment.PaymentFixtures;
import com.payroute.payment.PaymentProcessor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Phase 9: the read-only operations API contracts. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OpsApiTest extends AbstractIntegrationTest {

    @Autowired
    TestRestTemplate http;

    @Autowired
    PaymentFixtures fixtures;

    @Autowired
    PaymentProcessor processor;

    @LocalServerPort
    int port;

    private String paymentId;

    @BeforeEach
    void somePayments() {
        GW_A.reset();
        GW_B.reset();
        GW_C.reset();
        for (int i = 0; i < 3; i++) {
            var p = fixtures.create(12345, "AXIS");
            processor.process(p.id());
            paymentId = p.publicId();
        }
    }

    @Test
    void summaryReportsZeroImbalanceAndCounts() {
        var body = get("/ops/summary");
        assertThat(JsonPath.<Integer>read(body, "$.ledger_imbalance")).isZero();
        assertThat(JsonPath.<Integer>read(body, "$.payments_today")).isGreaterThanOrEqualTo(3);
        assertThat(JsonPath.<Object>read(body, "$.success_rate_last_hour")).isNotNull();
        assertThat(JsonPath.<String>read(body, "$.routing_algorithm")).isEqualTo("thompson");
        assertThat(JsonPath.<Object>read(body, "$.duplicate_charges")).isNotNull();
        assertThat(JsonPath.<Object>read(body, "$.unresolved_pending")).isNotNull();
    }

    @Test
    void gatewaysListsEveryConfiguredGateway() {
        var body = get("/ops/gateways?window=60m");
        List<String> names = JsonPath.read(body, "$.gateways[*].name");
        assertThat(names).containsExactly("gw_a", "gw_b", "gw_c");
        List<Integer> fees = JsonPath.read(body, "$.gateways[*].fee_bps");
        assertThat(fees).containsExactly(180, 200, 220);
        List<String> states = JsonPath.read(body, "$.gateways[*].circuit_state");
        assertThat(states).allSatisfy(s -> assertThat(s).isIn("CLOSED", "OPEN", "HALF_OPEN", "FORCED_OPEN"));
        List<Number> shares = JsonPath.read(body, "$.gateways[*].traffic_share"); // Double or BigDecimal
        assertThat(shares.stream().mapToDouble(Number::doubleValue).sum()).isBetween(0.999, 1.001);
    }

    @Test
    void trafficIsATimeSeriesWithSharesPerBucket() {
        var body = get("/ops/gateways/traffic?window=60m");
        assertThat(JsonPath.<Integer>read(body, "$.bucket_seconds")).isEqualTo(60);
        List<Object> points = JsonPath.read(body, "$.points");
        assertThat(points).isNotEmpty();
        assertThat(JsonPath.<List<Object>>read(body, "$.circuit_events")).isNotNull();
        assertThat(http.getForEntity("/ops/gateways/traffic?window=banana", String.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void paymentsListIsPaginatedWithAHardMaximum() {
        var body = get("/ops/payments?bank=AXIS&size=1000&page=0");
        assertThat(JsonPath.<Integer>read(body, "$.size")).isEqualTo(OpsQueries.MAX_PAGE_SIZE);
        List<String> banks = JsonPath.read(body, "$.items[*].bank");
        assertThat(banks).isNotEmpty().allSatisfy(b -> assertThat(b).isEqualTo("AXIS"));
        assertThat(JsonPath.<Object>read(body, "$.status_counts")).isNotNull();

        var page = get("/ops/payments?bank=AXIS&size=2&page=0");
        assertThat(JsonPath.<List<Object>>read(page, "$.items")).hasSize(2);
    }

    @Test
    void paymentDetailHasTimelineAndLedger() {
        var body = get("/ops/payments/" + paymentId);
        assertThat(JsonPath.<String>read(body, "$.timeline.payment.public_id")).isEqualTo(paymentId);
        assertThat(JsonPath.<List<Object>>read(body, "$.timeline.transitions")).hasSizeGreaterThanOrEqualTo(3);
        assertThat(JsonPath.<List<Object>>read(body, "$.timeline.attempts")).isNotEmpty();
        assertThat(JsonPath.<List<Object>>read(body, "$.ledger_entries")).hasSize(2);
        assertThat(http.getForEntity("/ops/payments/pay_nope", String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void opsEndpointsRejectMutatingVerbs() throws Exception {
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        var paths = List.of("/ops/summary", "/ops/gateways", "/ops/gateways/traffic", "/ops/payments",
                "/ops/payments/" + paymentId);
        for (String path : paths) {
            for (String verb : List.of("POST", "PUT", "PATCH", "DELETE")) {
                var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                        .timeout(Duration.ofSeconds(5))
                        .method(verb, HttpRequest.BodyPublishers.ofString("{}"))
                        .header("Content-Type", "application/json")
                        .build();
                int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
                assertThat(status).as("%s %s", verb, path).isEqualTo(405);
            }
        }
    }

    private String get(String path) {
        var response = http.getForEntity(path, String.class);
        assertThat(response.getStatusCode()).as(path).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }
}
