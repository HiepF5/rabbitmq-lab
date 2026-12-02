package com.fss.lab.consumer.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ScenarioDirectiveTest {

    @Test
    void disabledIgnoresHeaders() {
        var d = new ScenarioDirective(false).from(Map.of("x-test-scenario", "CRASH", "x-process-ms", "999"));
        assertThat(d.scenario()).isEqualTo(Scenario.OK);
        assertThat(d.processMs()).isZero();
    }

    @Test
    void enabledParsesScenarioAndClampsValues() {
        var d = new ScenarioDirective(true).from(Map.of(
                "x-test-scenario", "fail", "x-process-ms", "999999999", "x-fail-times", "500"));
        assertThat(d.scenario()).isEqualTo(Scenario.FAIL);
        assertThat(d.processMs()).isEqualTo(20_000);   // giới hạn chống DoS bằng header
        assertThat(d.failTimes()).isEqualTo(100);
    }

    @Test
    void unknownOrInvalidFallsBackToDefaults() {
        var d = new ScenarioDirective(true).from(Map.of("x-test-scenario", "???", "x-fail-times", "abc"));
        assertThat(d.scenario()).isEqualTo(Scenario.OK);
        assertThat(d.failTimes()).isEqualTo(1);
    }
}
