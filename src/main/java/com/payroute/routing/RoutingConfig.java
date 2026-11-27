package com.payroute.routing;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;

@Configuration
@EnableConfigurationProperties(RoutingProperties.class)
class RoutingConfig {

    @Bean
    StatsStore statsStore(StringRedisTemplate redis, Clock clock, RoutingProperties properties) {
        return new RedisStatsStore(redis, clock, properties.decayTau(), properties.statsTtl());
    }

    /** Only when a scorer URL is configured; the 50ms budget is not negotiable. */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnExpression("!'${payroute.scorer.url:}'.isBlank()")
    SuccessPredictor scoringClient(@org.springframework.beans.factory.annotation.Value("${payroute.scorer.url}") String url,
                                   @org.springframework.beans.factory.annotation.Value("${payroute.scorer.timeout:50ms}")
                                   java.time.Duration timeout,
                                   com.fasterxml.jackson.databind.ObjectMapper json) {
        return new ScoringClient(java.net.URI.create(url), timeout, json);
    }

    @Bean
    RoutingAlgorithm routingAlgorithm(RoutingProperties p, ObjectProvider<SuccessPredictor> predictor) {
        return switch (p.algorithm()) {
            case "static" -> new StaticWeightAlgorithm();
            case "rolling" -> new RollingSuccessRateAlgorithm(p.rollingExponent());
            case "thompson" -> new ThompsonSamplingAlgorithm(p.maxExplorationShare());
            case "model-thompson" -> new ModelPriorThompsonAlgorithm(p.maxExplorationShare(),
                    predictor.getIfAvailable(() -> (candidates, ctx) -> java.util.Map.of()),
                    p.modelPriorStrength());
            default -> throw new IllegalArgumentException("unknown routing algorithm " + p.algorithm());
        };
    }
}
