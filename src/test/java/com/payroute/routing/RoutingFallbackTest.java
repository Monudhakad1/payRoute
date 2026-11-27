package com.payroute.routing;

import com.payroute.gateway.GatewayDirectory;
import com.payroute.gateway.GatewayHealth;
import com.payroute.gateway.GatewayProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.net.ServerSocket;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Phase 6a: with Redis unreachable, routing still answers, using static weights. */
class RoutingFallbackTest {

    @Test
    void redisUnavailableFallsBackToStaticWeights() throws Exception {
        int deadPort;
        try (var s = new ServerSocket(0)) {
            deadPort = s.getLocalPort();
        }
        var factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", deadPort),
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofMillis(200)).build());
        factory.afterPropertiesSet();
        factory.start();
        try {
            var gw = new GatewayProperties.Gateway(URI.create("http://127.0.0.1:1"), Duration.ofSeconds(2),
                    Duration.ofSeconds(10), 200, 1);
            var props = new GatewayProperties(Map.of("gw_a", gw, "gw_b", gw, "gw_c", gw),
                    new GatewayProperties.Breaker(50, 80, Duration.ofSeconds(5), 20, 10, Duration.ofSeconds(15), 3));
            var directory = new GatewayDirectory(props, new GatewayHealth(props));
            var store = new RedisStatsStore(new StringRedisTemplate(factory), Clock.systemUTC(), Duration.ofMinutes(5),
                    Duration.ofDays(1));
            var meters = new SimpleMeterRegistry();
            var routingProps = new RoutingProperties("thompson", 20, Duration.ofMinutes(5), Duration.ofDays(1),
                    0.15, 8, 20);
            var engine = new RoutingEngine(directory, store, new ThompsonSamplingAlgorithm(0.15), routingProps,
                    Clock.systemUTC(), meters);

            var counts = new HashMap<String, Integer>();
            for (int i = 0; i < 60; i++) {
                var decision = engine.choose(new RoutingRequest("HDFC", "card", "MID", Set.of())).orElseThrow();
                assertThat(decision.algorithm()).isEqualTo("static");
                assertThat(decision.fellBackToStatic()).isTrue();
                counts.merge(decision.gateway(), 1, Integer::sum);
            }
            assertThat(counts.keySet()).containsExactlyInAnyOrder("gw_a", "gw_b", "gw_c");
            assertThat(meters.counter("payroute.routing.fallback").count()).isEqualTo(60.0);
        } finally {
            factory.destroy();
        }
    }
}
