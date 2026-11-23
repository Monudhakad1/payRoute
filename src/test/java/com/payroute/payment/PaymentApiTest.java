package com.payroute.payment;

import com.jayway.jsonpath.JsonPath;
import com.payroute.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Phase 2: the payment API and sequential idempotency. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PaymentApiTest extends AbstractIntegrationTest {

    private static final String BODY = """
            {"amount_minor": 425000, "currency": "INR", "order_id": "ord_99812"}
            """;

    @Autowired
    TestRestTemplate http;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void createPaymentReturns201AndPersistsRow() {
        var key = newKey();
        var response = post(key, BODY);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String publicId = JsonPath.read(response.getBody(), "$.public_id");
        assertThat(publicId).startsWith("pay_");
        assertThat(JsonPath.<String>read(response.getBody(), "$.status")).isEqualTo("CREATED");
        assertThat(JsonPath.<Integer>read(response.getBody(), "$.amount_minor")).isEqualTo(425000);
        assertThat(response.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("false");

        var row = jdbc.queryForMap("SELECT * FROM payments WHERE idempotency_key = ?", key);
        assertThat(row.get("public_id")).isEqualTo(publicId);
        assertThat(((Number) row.get("amount_minor")).longValue()).isEqualTo(425000L);
        assertThat(row.get("currency")).isEqualTo("INR");
        assertThat(row.get("status")).isEqualTo("CREATED");
        assertThat(row.get("order_id")).isEqualTo("ord_99812");
    }

    @Test
    void amountZeroOrNegativeIsRejected() {
        for (String amount : new String[] {"0", "-1", "-425000"}) {
            var response = post(newKey(),
                    "{\"amount_minor\": " + amount + ", \"currency\": \"INR\", \"order_id\": \"o1\"}");
            assertThat(response.getStatusCode()).as("amount %s", amount).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody()).contains("amount_minor");
        }
        assertThat(rowsFor("o1")).isZero();
    }

    @Test
    void fractionalAmountIsRejectedNotTruncated() {
        var response = post(newKey(), "{\"amount_minor\": 42.5, \"currency\": \"INR\", \"order_id\": \"o_frac\"}");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(rowsFor("o_frac")).isZero();
    }

    @Test
    void unsupportedCurrencyIsRejected() {
        var response = post(newKey(), "{\"amount_minor\": 100, \"currency\": \"USD\", \"order_id\": \"o_usd\"}");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("currency");
        assertThat(rowsFor("o_usd")).isZero();
    }

    @Test
    void missingIdempotencyKeyIsRejected() {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        var response = http.postForEntity("/v1/payments", new HttpEntity<>(
                "{\"amount_minor\": 100, \"currency\": \"INR\", \"order_id\": \"o_nokey\"}", headers), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("Idempotency-Key");
        assertThat(rowsFor("o_nokey")).isZero();
    }

    @Test
    void sameKeyTwiceReturnsSamePaymentId() {
        var key = newKey();
        var first = post(key, BODY);
        var second = post(key, BODY);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(JsonPath.<String>read(second.getBody(), "$.public_id"))
                .isEqualTo(JsonPath.<String>read(first.getBody(), "$.public_id"));
        assertThat(second.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
    }

    @Test
    void sameKeyTwiceCreatesOnlyOneRow() {
        var key = newKey();
        post(key, BODY);
        post(key, BODY);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payments WHERE idempotency_key = ?", Long.class, key))
                .isEqualTo(1L);
    }

    @Test
    void sameKeyWithDifferentBodyIsConflict() {
        var key = newKey();
        assertThat(post(key, BODY).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        var different = post(key, "{\"amount_minor\": 425001, \"currency\": \"INR\", \"order_id\": \"ord_99812\"}");
        assertThat(different.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(JsonPath.<String>read(different.getBody(), "$.error")).isEqualTo("idempotency_key_reused");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payments WHERE idempotency_key = ?", Long.class, key))
                .isEqualTo(1L);
    }

    private ResponseEntity<String> post(String key, String body) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Idempotency-Key", key);
        return http.postForEntity("/v1/payments", new HttpEntity<>(body, headers), String.class);
    }

    private long rowsFor(String orderId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM payments WHERE order_id = ?", Long.class, orderId);
    }

    private static String newKey() {
        return "key-" + UUID.randomUUID();
    }
}
