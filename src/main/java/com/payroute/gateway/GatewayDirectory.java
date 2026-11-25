package com.payroute.gateway;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Read-only facts about configured gateways, for routing and operations. */
@Component
public class GatewayDirectory {

    private final Map<String, GatewayProperties.Gateway> gateways;
    private final GatewayHealth health;

    public GatewayDirectory(GatewayProperties properties, GatewayHealth health) {
        this.gateways = new TreeMap<>(properties.registry());
        this.health = health;
    }

    public List<String> names() {
        return List.copyOf(gateways.keySet());
    }

    public int staticWeight(String gateway) {
        return gateways.get(gateway).staticWeight();
    }

    public int feeBps(String gateway) {
        return gateways.get(gateway).feeBps();
    }

    public boolean isRoutable(String gateway) {
        return health.isRoutable(gateway);
    }

    public String circuitState(String gateway) {
        return health.state(gateway);
    }

    public java.util.List<GatewayHealth.CircuitEvent> circuitEventsSince(java.time.Instant since) {
        return health.eventsSince(since);
    }
}
