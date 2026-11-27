package com.payroute.routing;

import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Routing statistics in Redis hashes {@code rs:<gw>|<bank>|<method>|<band>} with fields
 * s (decayed successes), f (decayed failures), t (last update, epoch ms).
 *
 * <p>Reads are one pipelined round trip for every segment of every candidate. Writes run a Lua
 * script so decay-then-increment is atomic per key, and happen off the request path.
 */
public class RedisStatsStore implements StatsStore {

    private static final DefaultRedisScript<Long> RECORD = new DefaultRedisScript<>("""
            local now = tonumber(ARGV[2])
            local tau = tonumber(ARGV[3])
            for _, key in ipairs(KEYS) do
              local v = redis.call('HMGET', key, 's', 'f', 't')
              local s = tonumber(v[1]) or 0
              local f = tonumber(v[2]) or 0
              local t = tonumber(v[3]) or now
              local dt = now - t
              if dt < 0 then dt = 0 end
              local k = math.exp(-dt / tau)
              s = s * k
              f = f * k
              if ARGV[1] == '1' then s = s + 1 else f = f + 1 end
              redis.call('HSET', key, 's', tostring(s), 'f', tostring(f), 't', tostring(now))
              redis.call('EXPIRE', key, tonumber(ARGV[4]))
            end
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final Clock clock;
    private final Duration tau;
    private final Duration ttl;

    public RedisStatsStore(StringRedisTemplate redis, Clock clock, Duration tau, Duration ttl) {
        this.redis = redis;
        this.clock = clock;
        this.tau = tau;
        this.ttl = ttl;
    }

    @Override
    public Map<Segment, SegmentStats> fetch(Collection<Segment> segments) {
        List<Segment> ordered = new ArrayList<>(segments);
        byte[][] fields = {bytes("s"), bytes("f"), bytes("t")};
        List<Object> replies = redis.executePipelined((RedisCallback<Object>) connection -> {
            for (var segment : ordered) {
                hmget(connection, segment, fields);
            }
            return null;
        });
        long now = clock.millis();
        var out = new HashMap<Segment, SegmentStats>();
        for (int i = 0; i < ordered.size(); i++) {
            @SuppressWarnings("unchecked")
            var values = (List<Object>) replies.get(i);
            if (values == null || values.get(0) == null) {
                continue;
            }
            double s = Double.parseDouble(values.get(0).toString());
            double f = Double.parseDouble(values.get(1).toString());
            long t = (long) Double.parseDouble(values.get(2).toString());
            double k = Decay.factor(now - t, tau);
            out.put(ordered.get(i), new SegmentStats(s * k, f * k));
        }
        return out;
    }

    @Override
    public void record(Segment leaf, boolean success, Instant at) {
        List<String> keys = leaf.lineage().stream().map(Segment::key).toList();
        redis.execute(RECORD, keys, success ? "1" : "0", Long.toString(at.toEpochMilli()),
                Long.toString(tau.toMillis()), Long.toString(ttl.toSeconds()));
    }

    private static void hmget(RedisConnection connection, Segment segment, byte[][] fields) {
        connection.hashCommands().hMGet(bytes(segment.key()), fields);
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
