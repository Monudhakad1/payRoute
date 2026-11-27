package com.payroute.routing;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties("payroute.routing")
public record RoutingProperties(
        @DefaultValue("thompson") String algorithm,
        @DefaultValue("20") double minSegmentSamples,
        @DefaultValue("5m") Duration decayTau,
        @DefaultValue("7d") Duration statsTtl,
        @DefaultValue("0.15") double maxExplorationShare,
        @DefaultValue("8") double rollingExponent,
        @DefaultValue("20") double modelPriorStrength) {
}
