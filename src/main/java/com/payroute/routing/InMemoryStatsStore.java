package com.payroute.routing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lock-free in-memory statistics with the same decay semantics as {@link RedisStatsStore}.
 * {@code compute} makes each per-segment update atomic; a sequence of reads is not a snapshot,
 * which routing tolerates.
 */
public class InMemoryStatsStore implements StatsStore {

    private record Cell(double s, double f, long t) {
    }

    private final Map<Segment, Cell> cells = new ConcurrentHashMap<>();
    private final Clock clock;
    private final Duration tau;

    public InMemoryStatsStore(Clock clock, Duration tau) {
        this.clock = clock;
        this.tau = tau;
    }

    @Override
    public Map<Segment, SegmentStats> fetch(Collection<Segment> segments) {
        long now = clock.millis();
        var out = new HashMap<Segment, SegmentStats>();
        for (var segment : segments) {
            var cell = cells.get(segment);
            if (cell != null) {
                double k = Decay.factor(now - cell.t(), tau);
                out.put(segment, new SegmentStats(cell.s() * k, cell.f() * k));
            }
        }
        return out;
    }

    @Override
    public void record(Segment leaf, boolean success, Instant at) {
        long now = at.toEpochMilli();
        for (var segment : leaf.lineage()) {
            cells.compute(segment, (key, old) -> {
                double s = 0;
                double f = 0;
                if (old != null) {
                    double k = Decay.factor(now - old.t(), tau);
                    s = old.s() * k;
                    f = old.f() * k;
                }
                return success ? new Cell(s + 1, f, now) : new Cell(s, f + 1, now);
            });
        }
    }
}
