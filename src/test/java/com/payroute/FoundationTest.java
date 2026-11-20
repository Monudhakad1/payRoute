package com.payroute;

import com.jayway.jsonpath.JsonPath;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Foundation tests: schema, timeouts and container wiring.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FoundationTest extends AbstractIntegrationTest {

    @Autowired
    ApplicationContext context;

    @Autowired
    Flyway flyway;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    RedisConnectionFactory redisConnectionFactory;

    @Autowired
    TestRestTemplate http;

    /** One row of information_schema.columns: what the payments table must look like. */
    record Column(String name, String type, String nullable, String key, String defaultValue, String extra) {}

    @Test
    void applicationStartsWithMySqlAndRedisContainers() {
        assertThat(context).isNotNull();

        // MySQL is reachable and is the database the app is using.
        var mysqlVersion = jdbc.queryForObject("SELECT VERSION()", String.class);
        assertThat(mysqlVersion).startsWith("8.");

        // Redis is reachable.
        try (var connection = redisConnectionFactory.getConnection()) {
            assertThat(connection.ping()).isEqualTo("PONG");
        }

        // Flyway applied V1 first, and every migration succeeded.
        List<MigrationInfo> applied = Arrays.asList(flyway.info().applied());
        assertThat(applied).isNotEmpty();
        var v1 = applied.getFirst();
        assertThat(v1.getVersion().getVersion()).isEqualTo("1");
        assertThat(v1.getDescription()).isEqualTo("create payments");
        assertThat(applied).allSatisfy(m -> assertThat(m.getState()).isEqualTo(MigrationState.SUCCESS));
        assertThat(flyway.info().pending()).isEmpty();
    }

    @Test
    void schemaMigratesOnStartup() {
        // Only the migrations' tables exist: proves Hibernate (ddl-auto) created nothing.
        var tables = jdbc.queryForList("""
                SELECT table_name
                FROM information_schema.tables
                WHERE table_schema = DATABASE()
                """, String.class);
        assertThat(tables).containsExactlyInAnyOrder("flyway_schema_history", "payments", "payment_transitions",
                "ledger_entries", "payment_attempts", "webhook_deliveries", "processed_events", "agent_proposals",
                "agent_audit");

        // The payments table starts with exactly the V1 columns, in this order, with these types.
        // Later migrations only append columns after them.
        var actual = jdbc.query("""
                SELECT column_name, column_type, is_nullable, column_key, column_default, extra
                FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'payments'
                ORDER BY ordinal_position
                """,
                (rs, i) -> new Column(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6)));

        assertThat(actual.subList(0, 10)).containsExactly(
                new Column("id",              "bigint",       "NO",  "PRI", null, "auto_increment"),
                new Column("public_id",       "varchar(40)",  "NO",  "UNI", null, ""),
                new Column("amount_minor",    "bigint",       "NO",  "",    null, ""),
                new Column("currency",        "char(3)",      "NO",  "",    null, ""),
                // MUL: V5 indexes status for the resolver's and the ops console's queries.
                new Column("status",          "varchar(20)",  "NO",  "MUL", null, ""),
                new Column("gateway",         "varchar(20)",  "YES", "",    null, ""),
                new Column("idempotency_key", "varchar(100)", "NO",  "UNI", null, ""),
                new Column("version",         "int",          "NO",  "",    "0",  ""),
                new Column("created_at",      "datetime(3)",  "NO",  "",    null, ""),
                new Column("updated_at",      "datetime(3)",  "NO",  "",    null, ""));
    }

    @Test
    void healthEndpointReportsDatabaseAndRedis() {
        ResponseEntity<String> response = http.getForEntity("/actuator/health", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        String body = response.getBody();
        assertThat(JsonPath.<String>read(body, "$.status")).isEqualTo("UP");
        assertThat(JsonPath.<String>read(body, "$.components.db.status")).isEqualTo("UP");
        assertThat(JsonPath.<String>read(body, "$.components.redis.status")).isEqualTo("UP");

        // Health is the only actuator endpoint exposed.
        assertThat(http.getForEntity("/actuator/env", String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }
}
