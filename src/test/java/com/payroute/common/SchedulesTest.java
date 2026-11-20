package com.payroute.common;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Duration;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests run with scheduling off, so a bad schedule only fails at real startup. This
 * catches it in the build: every default delay must be ISO-8601 (PT15S), which Spring's
 * fixedDelayString accepts; "15s" is rejected at startup.
 */
class SchedulesTest {

    @Test
    void everyScheduleDefaultIsAParsableDuration() {
        var methods = Arrays.stream(Schedules.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(Scheduled.class)).toList();
        assertThat(methods).hasSize(4);
        for (var m : methods) {
            String expr = m.getAnnotation(Scheduled.class).fixedDelayString();
            String dflt = expr.substring(expr.indexOf(':') + 1, expr.length() - 1);
            assertThat(Duration.parse(dflt)).as(m.getName()).isPositive();
        }
    }
}
