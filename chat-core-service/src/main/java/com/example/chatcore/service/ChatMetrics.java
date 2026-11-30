package com.example.chatcore.service;

import java.util.concurrent.TimeUnit;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.ValueAtPercentile;

import org.springframework.stereotype.Component;

/** Chat Core's own counters/timers (also visible at /actuator/metrics/chat.*). */
@Component
public class ChatMetrics {

    private final Counter accepted;
    private final Counter duplicates;
    private final Counter outboxPublished;
    private final Counter outboxFailures;
    private final Timer persist;

    public ChatMetrics(MeterRegistry registry) {
        this.accepted = Counter.builder("chat.messages.accepted")
                .description("Messages durably stored").register(registry);
        this.duplicates = Counter.builder("chat.messages.duplicates")
                .description("Retried sends resolved to an existing message").register(registry);
        this.outboxPublished = Counter.builder("chat.outbox.published")
                .description("Outbox events confirmed by the broker").register(registry);
        this.outboxFailures = Counter.builder("chat.outbox.failures")
                .description("Failed attempts to publish an outbox event").register(registry);
        this.persist = Timer.builder("chat.message.persist")
                .description("Time to store one message (transaction incl. sequence lock)")
                .publishPercentiles(0.5, 0.95)
                .register(registry);
    }

    public void accepted() { accepted.increment(); }

    public void duplicate() { duplicates.increment(); }

    public void outboxPublished() { outboxPublished.increment(); }

    public void outboxFailure() { outboxFailures.increment(); }

    public void recordPersist(long nanos) { persist.record(nanos, TimeUnit.NANOSECONDS); }

    public Snapshot snapshot(long outboxPending) {
        double p95 = Double.NaN;
        for (ValueAtPercentile v : persist.takeSnapshot().percentileValues()) {
            if (Math.abs(v.percentile() - 0.95) < 1e-9) {
                p95 = v.value(TimeUnit.MILLISECONDS);
            }
        }
        return new Snapshot(accepted.count(), duplicates.count(), outboxPublished.count(),
                outboxFailures.count(), outboxPending, persist.count(),
                persist.mean(TimeUnit.MILLISECONDS), Double.isNaN(p95) ? 0.0 : p95);
    }

    public record Snapshot(double messagesAccepted, double duplicatesIgnored, double outboxPublished,
                           double outboxFailures, long outboxPending, long persistCount,
                           double persistMeanMs, double persistP95Ms) {
    }
}
