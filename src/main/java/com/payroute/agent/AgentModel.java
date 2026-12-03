package com.payroute.agent;

import java.util.List;
import java.util.Map;

/**
 * A language model that can ask for tool calls. Claude in production; a scripted stand-in in
 * tests and in the deterministic eval check. The model only ever produces text and tool-call
 * requests: what a tool call does is decided by {@link IncidentTools}, never by the model.
 */
public interface AgentModel {

    /** A tool as the model sees it: name, description and a JSON schema for its input. */
    record ToolSpec(String name, String description, Map<String, Object> properties, List<String> required) {
    }

    record ToolCall(String id, String name, Map<String, Object> input) {
    }

    record ToolResult(String callId, String content, boolean isError) {
    }

    /** One model response: text, requested calls, and why it stopped (end_turn, tool_use, refusal, ...). */
    record Turn(String text, List<ToolCall> calls, String stopReason) {
    }

    interface Session {
        /** The first call passes no results; later calls pass the results of the previous turn's calls. */
        Turn next(List<ToolResult> results);
    }

    Session start(String system, String question, List<ToolSpec> tools);

    String name();
}
