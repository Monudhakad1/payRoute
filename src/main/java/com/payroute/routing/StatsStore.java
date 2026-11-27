package com.payroute.routing;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;

/** Where routing statistics live. Redis in production, memory in the simulator and unit tests. */
public interface StatsStore {

    /** One round trip for all requested segments. Missing segments are absent from the map. */
    Map<Segment, SegmentStats> fetch(Collection<Segment> segments);

    /** Records one outcome against a leaf segment and all its ancestors. */
    void record(Segment leaf, boolean success, Instant at);
}
