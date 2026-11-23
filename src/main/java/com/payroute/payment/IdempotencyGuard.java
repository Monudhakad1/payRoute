package com.payroute.payment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Fast-path idempotency claim in Redis (SET NX). It is an optimisation that keeps 49 of 50
 * concurrent duplicates away from the database; the unique constraint on
 * {@code payments.idempotency_key} is the real guarantee and holds when Redis is down.
 *
 * <p>The claim starts with a short TTL and is extended to the full retention only after the
 * payment row commits. If the process dies between claim and insert, the claim expires in
 * seconds instead of blocking a real customer's key for a day.
 */
@Component
class IdempotencyGuard {

    enum Claim { CLAIMED, HELD_BY_OTHER, REDIS_UNAVAILABLE }

    private static final Logger log = LoggerFactory.getLogger(IdempotencyGuard.class);

    private final StringRedisTemplate redis;
    private final Duration inFlightTtl;
    private final Duration retention;

    IdempotencyGuard(StringRedisTemplate redis,
                     @Value("${payroute.idempotency.in-flight-ttl:30s}") Duration inFlightTtl,
                     @Value("${payroute.idempotency.retention:24h}") Duration retention) {
        this.redis = redis;
        this.inFlightTtl = inFlightTtl;
        this.retention = retention;
    }

    Claim claim(String key, String requestHash) {
        try {
            Boolean won = redis.opsForValue().setIfAbsent(redisKey(key), "in-flight:" + requestHash, inFlightTtl);
            return Boolean.TRUE.equals(won) ? Claim.CLAIMED : Claim.HELD_BY_OTHER;
        } catch (DataAccessException e) {
            log.warn("Redis unavailable for idempotency claim; relying on the database constraint: {}", e.getMessage());
            return Claim.REDIS_UNAVAILABLE;
        }
    }

    /** After commit: keep the key for the full retention window. Best effort. */
    void confirm(String key, String requestHash) {
        try {
            redis.opsForValue().set(redisKey(key), "done:" + requestHash, retention);
        } catch (DataAccessException e) {
            log.warn("Could not extend idempotency claim for {}: {}", key, e.getMessage());
        }
    }

    /** The insert failed for a reason other than a duplicate: let a retry claim again. */
    void release(String key) {
        try {
            redis.delete(redisKey(key));
        } catch (DataAccessException e) {
            log.warn("Could not release idempotency claim for {}: {}", key, e.getMessage());
        }
    }

    private static String redisKey(String key) {
        return "idem:" + key;
    }
}
