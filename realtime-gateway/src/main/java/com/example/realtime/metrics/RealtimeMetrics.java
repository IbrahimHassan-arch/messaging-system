package com.example.realtime.metrics;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

import io.micrometer.core.instrument.MeterRegistry;

import org.springframework.stereotype.Component;

/** Live numbers for the dashboard (GET /api/realtime/metrics) and the report's performance section. */
@Component
public class RealtimeMetrics {

    private static final int WINDOW = 5000;

    private static final class SessionInfo {
        final UUID userId;
        final String username;
        final Instant connectedAt = Instant.now();
        final AtomicLong sent = new AtomicLong();

        SessionInfo(UUID userId, String username) {
            this.userId = userId;
            this.username = username;
        }
    }

    public record SessionView(String sessionId, UUID userId, String username, Instant connectedAt,
                              long messagesSent) {
    }

    public record Snapshot(Instant time, Instant startedAt, int activeSessions, long sessionsOpened,
                           long sendsReceived, long sendsAccepted, long sendsDuplicate, long sendsRejected,
                           long sendsUnavailable, long eventsConsumed, long eventsDuplicate, long eventsFailed,
                           LatencyWindow.Stats sendToAckMs, LatencyWindow.Stats storeToBroadcastMs,
                           List<SessionView> sessions) {
    }

    private final Instant startedAt = Instant.now();
    private final AtomicInteger activeSessions = new AtomicInteger();
    private final LongAdder sessionsOpened = new LongAdder();
    private final LongAdder sendsReceived = new LongAdder();
    private final LongAdder sendsAccepted = new LongAdder();
    private final LongAdder sendsDuplicate = new LongAdder();
    private final LongAdder sendsRejected = new LongAdder();
    private final LongAdder sendsUnavailable = new LongAdder();
    private final LongAdder eventsConsumed = new LongAdder();
    private final LongAdder eventsDuplicate = new LongAdder();
    private final LongAdder eventsFailed = new LongAdder();
    private final LatencyWindow sendToAck = new LatencyWindow(WINDOW);
    private final LatencyWindow storeToBroadcast = new LatencyWindow(WINDOW);
    private final Map<String, SessionInfo> sessions = new ConcurrentHashMap<>();

    public RealtimeMetrics(MeterRegistry registry) {
        registry.gauge("realtime.sessions.active", activeSessions);
    }

    public void sessionOpened(String sessionId, UUID userId, String username) {
        if (sessions.putIfAbsent(sessionId, new SessionInfo(userId, username)) == null) {
            activeSessions.incrementAndGet();
            sessionsOpened.increment();
        }
    }

    public void sessionClosed(String sessionId) {
        if (sessions.remove(sessionId) != null) {
            activeSessions.decrementAndGet();
        }
    }

    public void sendReceived(String sessionId) {
        sendsReceived.increment();
        SessionInfo info = sessionId == null ? null : sessions.get(sessionId);
        if (info != null) {
            info.sent.incrementAndGet();
        }
    }

    public void sendAccepted(boolean duplicate, long ackNanos) {
        if (duplicate) {
            sendsDuplicate.increment();
        } else {
            sendsAccepted.increment();
        }
        sendToAck.record(ackNanos);
    }

    public void sendRejected() { sendsRejected.increment(); }

    public void sendUnavailable(long ackNanos) {
        sendsUnavailable.increment();
        sendToAck.record(ackNanos);
    }

    /** lagNanos = time between Chat Core storing the message and this gateway broadcasting it. */
    public void eventDelivered(long lagNanos) {
        eventsConsumed.increment();
        storeToBroadcast.record(lagNanos);
    }

    public void eventDuplicate() { eventsDuplicate.increment(); }

    public void eventFailed() { eventsFailed.increment(); }

    public Snapshot snapshot() {
        List<SessionView> views = sessions.entrySet().stream()
                .map(e -> new SessionView(e.getKey(), e.getValue().userId, e.getValue().username,
                        e.getValue().connectedAt, e.getValue().sent.get()))
                .sorted(Comparator.comparing(SessionView::connectedAt))
                .toList();
        return new Snapshot(Instant.now(), startedAt, activeSessions.get(), sessionsOpened.sum(),
                sendsReceived.sum(), sendsAccepted.sum(), sendsDuplicate.sum(), sendsRejected.sum(),
                sendsUnavailable.sum(), eventsConsumed.sum(), eventsDuplicate.sum(), eventsFailed.sum(),
                sendToAck.stats(), storeToBroadcast.stats(), views);
    }
}
