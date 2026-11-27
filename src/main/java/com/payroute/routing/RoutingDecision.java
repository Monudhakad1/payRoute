package com.payroute.routing;

public record RoutingDecision(String gateway, String algorithm, boolean fellBackToStatic) {
}
