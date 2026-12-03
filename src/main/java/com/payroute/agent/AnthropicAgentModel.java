package com.payroute.agent;

import com.anthropic.client.AnthropicClient;
import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageParam;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.Tool;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.fasterxml.jackson.core.type.TypeReference;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Claude through the official Anthropic Java SDK, with a hand-written tool loop (the loop lives in
 * {@link IncidentInvestigator}, so it is the same for Claude and for the scripted test model).
 *
 * <p>Each session keeps the native message history and appends every response unchanged
 * ({@code Message.toParam()}), so thinking blocks travel back with the tool results as the API
 * requires. Thinking is adaptive (always on for this model); effort is set explicitly.
 * Server-side refusal fallbacks are requested; a refusal that still comes back ends the
 * investigation with no hypothesis.
 */
public final class AnthropicAgentModel implements AgentModel {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final Supplier<AnthropicClient> client;
    private final String model;
    private final OutputConfig.Effort effort;

    public AnthropicAgentModel(Supplier<AnthropicClient> client, String model, OutputConfig.Effort effort) {
        this.client = client;
        this.model = model;
        this.effort = effort;
    }

    @Override
    public String name() {
        return model;
    }

    @Override
    public Session start(String system, String question, List<ToolSpec> tools) {
        var sdkTools = tools.stream().map(AnthropicAgentModel::tool).toList();
        var history = new ArrayList<MessageParam>();
        history.add(MessageParam.ofUser(question));

        return results -> {
            if (!results.isEmpty()) {
                // All results of one turn go back in a single user message.
                history.add(MessageParam.ofUserOfContentBlockParams(results.stream()
                        .map(r -> ContentBlockParam.ofToolResult(ToolResultBlockParam.builder()
                                .toolUseId(r.callId()).content(r.content()).isError(r.isError()).build()))
                        .toList()));
            }
            var params = MessageCreateParams.builder()
                    .model(model)
                    .maxTokens(16_000L)
                    .system(system)
                    .outputConfig(OutputConfig.builder().effort(effort).build())
                    .messages(history)
                    .putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
                    .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"));
            sdkTools.forEach(params::addTool);

            Message response = client.get().messages().create(params.build());
            history.add(response.toParam());

            var text = new StringBuilder();
            var calls = new ArrayList<ToolCall>();
            for (var block : response.content()) {
                block.text().ifPresent(t -> text.append(t.text()));
                block.toolUse().ifPresent(u -> calls.add(new ToolCall(u.id(), u.name(), input(u._input()))));
            }
            String stop = response.stopReason().map(s -> s.asString()).orElse("unknown");
            return new Turn(text.toString(), calls, stop);
        };
    }

    private static Map<String, Object> input(JsonValue raw) {
        try {
            Map<String, Object> m = raw.convert(MAP);
            return m == null ? Map.of() : m;
        } catch (RuntimeException e) {
            return Map.of(); // validated by IncidentTools; an empty input becomes an error result
        }
    }

    private static Tool tool(ToolSpec spec) {
        var props = Tool.InputSchema.Properties.builder();
        spec.properties().forEach((k, v) -> props.putAdditionalProperty(k, JsonValue.from(v)));
        return Tool.builder()
                .name(spec.name())
                .description(spec.description())
                .inputSchema(Tool.InputSchema.builder().properties(props.build()).required(spec.required()).build())
                .build();
    }
}
