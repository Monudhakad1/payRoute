package com.payroute.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

/** RestClient over the JDK HttpClient, with explicit connect and read timeouts. */
public class RestGatewayClient implements GatewayClient {

    private final String name;
    private final RestClient http;
    private final ObjectMapper json;
    private final Duration connectTimeout;
    private final Duration readTimeout;

    public RestGatewayClient(String name, GatewayProperties.Gateway config, ObjectMapper json) {
        this.name = name;
        this.json = json;
        this.connectTimeout = config.connectTimeout();
        this.readTimeout = config.readTimeout();
        var httpClient = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        var factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(readTimeout);
        this.http = RestClient.builder()
                .baseUrl(config.baseUrl().toString())
                .requestFactory(factory)
                .build();
    }

    @Override
    public String name() {
        return name;
    }

    public Duration connectTimeout() {
        return connectTimeout;
    }

    public Duration readTimeout() {
        return readTimeout;
    }

    @Override
    public GatewayWireResponse charge(ChargeRequest request) {
        String body = http.post().uri("/charges")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", request.reference())
                .body(toJson(new WireCharge(request.reference(), request.amountMinor(), request.currency(),
                        request.bank(), request.paymentMethod())))
                .retrieve()
                .body(String.class);
        return parse(body);
    }

    @Override
    public GatewayWireResponse status(String reference) {
        try {
            String body = http.get().uri("/charges/{reference}", reference).retrieve().body(String.class);
            return parse(body);
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode() == HttpStatus.NOT_FOUND) {
                return null;
            }
            throw e;
        }
    }

    private String toJson(WireCharge charge) {
        try {
            return json.writeValueAsString(charge);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private GatewayWireResponse parse(String body) {
        if (body == null || body.isBlank()) {
            throw new MalformedGatewayResponseException("empty body", null);
        }
        try {
            return json.readValue(body, GatewayWireResponse.class);
        } catch (Exception e) {
            throw new MalformedGatewayResponseException("unparseable body", e);
        }
    }

    /** Wire format of a charge request, snake_case like the rest of the API. */
    record WireCharge(String reference, long amountMinor, String currency, String bank, String paymentMethod) {
    }
}
