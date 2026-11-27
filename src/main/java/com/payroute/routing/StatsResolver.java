package com.payroute.routing;

import java.util.Map;

/**
 * Segment fallback: use the most specific segment with enough samples; otherwise walk up the
 * lineage. The gateway-wide root is used even when sparse, because it is the best available.
 */
public final class StatsResolver {

    private StatsResolver() {
    }

    public static SegmentStats resolve(Segment leaf, Map<Segment, SegmentStats> stats, double minSamples) {
        var lineage = leaf.lineage();
        for (var segment : lineage) {
            var s = stats.get(segment);
            if (s != null && s.samples() >= minSamples) {
                return s;
            }
        }
        return stats.getOrDefault(lineage.getLast(), SegmentStats.EMPTY);
    }
}
