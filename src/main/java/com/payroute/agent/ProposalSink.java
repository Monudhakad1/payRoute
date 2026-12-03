package com.payroute.agent;

/** The only thing the agent can write: a proposal row that does nothing until a human approves it. */
public interface ProposalSink {

    long propose(String traceId, ProposalAction action, String target, String rationale);
}
