package com.payroute.agent;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.messages.OutputConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

@Configuration
public class AgentConfig {

    /**
     * Claude, when the agent is enabled. Credentials: ANTHROPIC_API_KEY if set, otherwise whatever
     * the SDK finds in the environment (for example a profile from {@code ant auth login}). The
     * client is built on first use, so the application starts without credentials.
     */
    @Bean
    @ConditionalOnProperty(name = "payroute.agent.enabled", havingValue = "true", matchIfMissing = true)
    AgentModel claude(@Value("${payroute.agent.api-key:}") String apiKey,
                      @Value("${payroute.agent.model:claude-opus-5-5}") String model,
                      @Value("${payroute.agent.effort:high}") String effort,
                      @Value("${payroute.agent.timeout:120s}") Duration timeout) {
        var holder = new AtomicReference<AnthropicClient>();
        Supplier<AnthropicClient> client = () -> holder.updateAndGet(c -> {
            if (c != null) {
                return c;
            }
            var builder = AnthropicOkHttpClient.builder().fromEnv().timeout(timeout).maxRetries(2);
            if (!apiKey.isBlank()) {
                builder.apiKey(apiKey);
            }
            return builder.build();
        });
        return new AnthropicAgentModel(client, model, OutputConfig.Effort.of(effort));
    }
}
