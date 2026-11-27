package com.payroute.routing;

/** A routable gateway with its configured weight and its resolved statistics. */
public record Candidate(String gateway, int staticWeight, SegmentStats stats) {
}
