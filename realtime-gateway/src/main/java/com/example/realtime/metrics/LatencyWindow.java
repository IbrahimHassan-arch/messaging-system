package com.example.realtime.metrics;

import java.util.Arrays;

/** Keeps the last N latency samples (nanoseconds) and reports mean / p50 / p95 / max in milliseconds. */
public final class LatencyWindow {

    public record Stats(long samplesInWindow, long totalSamples, double meanMs, double p50Ms, double p95Ms,
                        double maxMs) {
        public static final Stats EMPTY = new Stats(0, 0, 0, 0, 0, 0);
    }

    private final long[] ring;
    private int next;
    private int size;
    private long total;

    public LatencyWindow(int capacity) {
        this.ring = new long[capacity];
    }

    public synchronized void record(long nanos) {
        ring[next] = Math.max(0, nanos);
        next = (next + 1) % ring.length;
        if (size < ring.length) {
            size++;
        }
        total++;
    }

    public synchronized Stats stats() {
        if (size == 0) {
            return Stats.EMPTY;
        }
        long[] copy = Arrays.copyOf(ring, size);
        Arrays.sort(copy);
        double sum = 0;
        for (long v : copy) {
            sum += v;
        }
        return new Stats(size, total, toMs(sum / size), toMs(percentile(copy, 0.50)),
                toMs(percentile(copy, 0.95)), toMs(copy[size - 1]));
    }

    private static long percentile(long[] sorted, double p) {
        int index = (int) Math.ceil(p * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, index))];
    }

    private static double toMs(double nanos) {
        return Math.round(nanos / 1_000.0) / 1_000.0; // ms with 3 decimals
    }
}
