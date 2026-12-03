package com.payroute.agent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

/**
 * A stand-in for Claude that follows a script: each turn is computed from the results of the
 * previous turn. It exercises the real loop, tools, audit and proposals without a network call.
 */
final class ScriptedModel implements AgentModel {

    private final Function<List<List<ToolResult>>, List<ToolCall>> script;
    final List<List<ToolResult>> seen = Collections.synchronizedList(new ArrayList<>());

    /** {@code script} gets every result batch seen so far and returns the next turn's calls (empty = end). */
    ScriptedModel(Function<List<List<ToolResult>>, List<ToolCall>> script) {
        this.script = script;
    }

    /** Plays fixed turns in order. */
    static ScriptedModel of(List<List<ToolCall>> turns) {
        return new ScriptedModel(history -> history.size() < turns.size() ? turns.get(history.size()) : List.of());
    }

    @Override
    public Session start(String system, String question, List<ToolSpec> tools) {
        var history = new ArrayList<List<ToolResult>>();
        return results -> {
            if (!results.isEmpty() || !history.isEmpty()) {
                history.add(results);
                seen.add(results);
            }
            var calls = script.apply(List.copyOf(history));
            return new Turn("turn " + (history.size() + 1), calls, calls.isEmpty() ? "end_turn" : "tool_use");
        };
    }

    @Override
    public String name() {
        return "scripted";
    }

    static ToolCall call(String id, String name, java.util.Map<String, Object> input) {
        return new ToolCall(id, name, input);
    }
}
