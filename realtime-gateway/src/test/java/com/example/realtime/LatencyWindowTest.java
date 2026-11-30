package com.example.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.realtime.metrics.LatencyWindow;

import org.junit.jupiter.api.Test;

class LatencyWindowTest {

    @Test
    void reportsPercentilesInMilliseconds() {
        LatencyWindow window = new LatencyWindow(1000);
        for (int ms = 1; ms <= 100; ms++) {
            window.record(ms * 1_000_000L);
        }
        LatencyWindow.Stats stats = window.stats();
        assertThat(stats.samplesInWindow()).isEqualTo(100);
        assertThat(stats.p50Ms()).isEqualTo(50.0);
        assertThat(stats.p95Ms()).isEqualTo(95.0);
        assertThat(stats.maxMs()).isEqualTo(100.0);
        assertThat(stats.meanMs()).isEqualTo(50.5);
    }

    @Test
    void windowKeepsOnlyTheNewestSamples() {
        LatencyWindow window = new LatencyWindow(10);
        for (int i = 0; i < 25; i++) {
            window.record(1_000_000L);
        }
        assertThat(window.stats().samplesInWindow()).isEqualTo(10);
        assertThat(window.stats().totalSamples()).isEqualTo(25);
    }

    @Test
    void emptyWindowIsAllZero() {
        assertThat(new LatencyWindow(10).stats()).isEqualTo(LatencyWindow.Stats.EMPTY);
    }
}
