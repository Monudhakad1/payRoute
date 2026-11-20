package com.payroute;

import com.payroute.support.MerchantStub;
import com.payroute.support.StubGateway;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Real MySQL 8, Redis 7 and Kafka for every integration test (H2 behaves differently under
 * locking), plus three scriptable stub gateways and a merchant webhook endpoint on the network.
 *
 * <p>Singleton containers: started once per JVM and shared by every test class. Per-class
 * {@code @Container} fields would restart the containers between classes while Spring keeps
 * its cached context pointing at the old, dead ports.
 *
 * <p>Background jobs and automatic processing are switched off: tests drive each step
 * explicitly, so results do not depend on scheduler timing.
 */
public abstract class AbstractIntegrationTest {

    protected static final MySQLContainer<?> MYSQL = new MySQLContainer<>(DockerImageName.parse("mysql:8"))
            .withDatabaseName("payroute")
            .withUsername("payroute")
            .withPassword("payroute")
            // Triggers (append-only ledger) need this when binary logging is on; UTC server clock.
            .withCommand("--log-bin-trust-function-creators=1", "--default-time-zone=+00:00");

    protected static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7"))
            .withExposedPorts(6379);

    protected static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka-native:3.8.0"));

    protected static final StubGateway GW_A = StubGateway.start("gw_a");
    protected static final StubGateway GW_B = StubGateway.start("gw_b");
    protected static final StubGateway GW_C = StubGateway.start("gw_c");
    protected static final MerchantStub MERCHANT = MerchantStub.start();

    static {
        MYSQL.start();
        REDIS.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void containerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "15");

        registry.add("payroute.scheduling.enabled", () -> "false");
        registry.add("payroute.processing.auto-start", () -> "false");
        for (var gw : new StubGateway[] {GW_A, GW_B, GW_C}) {
            registry.add("payroute.gateways[" + gw.name() + "].base-url", gw::baseUrl);
            registry.add("payroute.gateways[" + gw.name() + "].connect-timeout", () -> "500ms");
            registry.add("payroute.gateways[" + gw.name() + "].read-timeout", () -> "800ms");
        }
        registry.add("payroute.circuit-breaker.wait-in-open", () -> "300ms");
        registry.add("payroute.resolver.backoff-base", () -> "10ms");
        registry.add("payroute.resolver.backoff-max", () -> "50ms");
        registry.add("payroute.resolver.first-poll-delay", () -> "0s");
        registry.add("payroute.resolver.not-found-grace", () -> "0s");
        registry.add("payroute.webhook.merchant-url", MERCHANT::url);
        registry.add("payroute.webhook.retry-budget", () -> "3");
        registry.add("payroute.webhook.backoff-base", () -> "50ms");
        registry.add("payroute.webhook.read-timeout", () -> "500ms");
    }
}
