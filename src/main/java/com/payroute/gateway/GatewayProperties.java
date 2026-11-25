package com.payroute.gateway;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

/**
 * {@code payroute.gateways[<name>].*} and {@code payroute.circuit-breaker.*}. Gateway names
 * contain underscores, so YAML keys use bracket notation ({@code "[gw_a]"}) to stop Spring's
 * relaxed binding from stripping them. Connect 2s and read 10s by default (rule 1), each
 * overridable per gateway.
 */
@ConfigurationProperties("payroute")
public record GatewayProperties(Map<String, Gateway> gateways, @DefaultValue Breaker circuitBreaker) {

    public GatewayProperties {
        gateways = gateways == null ? Map.of() : Map.copyOf(gateways);
    }

    public Map<String, Gateway> registry() {
        return gateways;
    }

    public Breaker breaker() {
        return circuitBreaker;
    }

    public record Gateway(
            URI baseUrl,
            @DefaultValue("2s") Duration connectTimeout,
            @DefaultValue("10s") Duration readTimeout,
            @DefaultValue("200") int feeBps,
            @DefaultValue("1") int staticWeight) {
    }

    public record Breaker(
            @DefaultValue("50") float failureRateThreshold,
            @DefaultValue("80") float slowCallRateThreshold,
            @DefaultValue("5s") Duration slowCallDuration,
            @DefaultValue("20") int slidingWindowSize,
            @DefaultValue("10") int minimumCalls,
            @DefaultValue("15s") Duration waitInOpen,
            @DefaultValue("3") int halfOpenCalls) {
    }
}
