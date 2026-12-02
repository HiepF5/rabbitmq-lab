package com.fss.lab.consumer.application;

import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Đọc kịch bản từ header. Khi lab.scenarios-enabled=false (mặc định) luôn trả OK → header bị bỏ qua. */
@Component
public class ScenarioDirective {

    public static final String H_SCENARIO = "x-test-scenario";
    public static final String H_PROCESS_MS = "x-process-ms";
    public static final String H_FAIL_TIMES = "x-fail-times";
    private static final long MAX_PROCESS_MS = 20_000;   // prefetch 10 x 20s < consumer_timeout 300s

    public record Directive(Scenario scenario, long processMs, int failTimes) {
    }

    private final boolean enabled;

    public ScenarioDirective(@Value("${lab.scenarios-enabled:false}") boolean enabled) {
        this.enabled = enabled;
    }

    public Directive from(Map<String, Object> headers) {
        if (!enabled) {
            return new Directive(Scenario.OK, 0, 0);
        }
        return new Directive(
                Scenario.parse(headers.get(H_SCENARIO)),
                clamp(toLong(headers.get(H_PROCESS_MS), 0), 0, MAX_PROCESS_MS),
                (int) clamp(toLong(headers.get(H_FAIL_TIMES), 1), 0, 100));
    }

    private static long toLong(Object v, long def) {
        if (v == null) {
            return def;
        }
        try {
            return Long.parseLong(v.toString().trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static long clamp(long v, long min, long max) {
        return Math.max(min, Math.min(max, v));
    }
}
