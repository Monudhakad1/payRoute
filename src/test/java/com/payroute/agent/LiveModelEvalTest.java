package com.payroute.agent;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.messages.OutputConfig;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real eval: Claude investigates all 48 scripted incidents. Calls the API (costs money), so it
 * is excluded from the normal build. Run it explicitly:
 *
 * <pre>
 *   ant auth login            # or set ANTHROPIC_API_KEY
 *   mvn test -Dtest=LiveModelEvalTest -Dgroups=live-model -DexcludedGroups=
 * </pre>
 *
 * The score it prints, with its denominator, is the only agent accuracy figure the project uses.
 */
@Tag("live-model")
class LiveModelEvalTest {

    @Test
    void claudeRootCauseAccuracyOnScriptedIncidents() throws Exception {
        String modelId = System.getenv().getOrDefault("AGENT_MODEL", "claude-opus-5-5");
        var client = AnthropicOkHttpClient.builder().fromEnv().timeout(Duration.ofSeconds(120)).build();
        var model = new AnthropicAgentModel(() -> client, modelId,
                OutputConfig.Effort.of(System.getenv().getOrDefault("AGENT_EFFORT", "high")));

        var report = EvalHarness.run(modelId, i -> model, ScriptedIncidents.all());

        System.out.println(report.table());
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target/agent-eval.txt"), report.table());
        assertThat(report.total()).isEqualTo(48);
    }
}
