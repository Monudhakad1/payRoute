package com.payroute.payment;

import com.payroute.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Redis is paused (accepts connections, answers nothing), so every claim times out. The database
 * unique constraint alone must still yield exactly one payment for 20 concurrent duplicates.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RedisDownIdempotencyTest extends AbstractIntegrationTest {

    @Autowired
    PaymentService payments;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void redisDownStillPreventsDuplicateViaUniqueConstraint() throws Exception {
        var key = "redis-down-" + UUID.randomUUID();
        var request = new NewPayment(5000, "INR", "ord_rd", "card", "HDFC");
        var docker = REDIS.getDockerClient();
        docker.pauseContainerCmd(REDIS.getContainerId()).exec();
        try {
            int n = 20;
            var start = new CountDownLatch(1);
            var futures = new ArrayList<Future<CreatePaymentResult>>();
            try (var pool = Executors.newFixedThreadPool(n)) {
                for (int i = 0; i < n; i++) {
                    futures.add(pool.submit(() -> {
                        start.await();
                        return payments.createPayment(key, request);
                    }));
                }
                start.countDown();
                var ids = new HashSet<String>();
                int created = 0;
                for (var f : futures) {
                    var result = f.get(60, TimeUnit.SECONDS);
                    ids.add(result.payment().publicId());
                    if (!result.replayed()) {
                        created++;
                    }
                }
                assertThat(ids).hasSize(1);
                assertThat(created).isEqualTo(1);
            }
        } finally {
            docker.unpauseContainerCmd(REDIS.getContainerId()).exec();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payments WHERE idempotency_key = ?", Long.class, key))
                .isEqualTo(1L);
    }
}
