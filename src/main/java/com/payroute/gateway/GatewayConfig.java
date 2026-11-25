package com.payroute.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.LinkedHashMap;
import java.util.Map;

@Configuration
@EnableConfigurationProperties(GatewayProperties.class)
class GatewayConfig {

    @Bean
    Map<String, GatewayClient> gatewayClients(GatewayProperties properties, ObjectMapper json) {
        var clients = new LinkedHashMap<String, GatewayClient>();
        properties.registry().forEach((name, config) -> clients.put(name, new RestGatewayClient(name, config, json)));
        return Map.copyOf(clients);
    }
}
