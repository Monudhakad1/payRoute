package com.payroute.agent;

/** Append-only record of an investigation, under one trace id. */
public interface AuditSink {

    enum Kind { QUESTION, MODEL_TEXT, TOOL_CALL, TOOL_RESULT, HYPOTHESIS, PROPOSAL, STOPPED, DECISION, EXECUTION }

    void append(String traceId, Kind kind, String content);
}
