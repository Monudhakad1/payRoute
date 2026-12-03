package com.payroute.agent;

import java.util.List;

/** The agent's conclusion. Recorded and shown to an operator; it changes nothing by itself. */
public record Hypothesis(RootCause rootCause, double confidence, String gateway, String bank, String summary,
                         List<String> evidence) {
}
