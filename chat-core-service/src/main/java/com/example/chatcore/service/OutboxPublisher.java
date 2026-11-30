package com.example.chatcore.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.example.chatcore.config.RabbitConfig;
import com.example.chatcore.domain.OutboxEvent;
import com.example.chatcore.repository.OutboxEventRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Transactional outbox relay: reads unpublished rows and sends them to RabbitMQ.
 * A row is marked published ONLY after the broker confirms it (publisher confirm), so a broker
 * outage can never lose an accepted message: the row simply stays unpublished and is retried
 * with exponential backoff. Delivery is therefore at-least-once; consumers deduplicate by eventId.
 * Events are published oldest first and the loop stops at the first failure to preserve order.
 * (Assumes one Chat Core instance publishes; a second instance would only cause duplicates,
 * which consumers already ignore.)
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final long CONFIRM_TIMEOUT_SECONDS = 5;

    private final OutboxEventRepository outbox;
    private final RabbitTemplate rabbit;
    private final ChatMetrics metrics;
    private final TransactionTemplate tx;
    private final boolean enabled;
    private final int batchSize;
    private final AtomicBoolean nudgeQueued = new AtomicBoolean();
    private final ExecutorService nudger = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "outbox-nudge");
        t.setDaemon(true);
        return t;
    });

    public OutboxPublisher(OutboxEventRepository outbox,
                           RabbitTemplate rabbit,
                           ChatMetrics metrics,
                           PlatformTransactionManager transactionManager,
                           @Value("${chat.outbox.enabled:true}") boolean enabled,
                           @Value("${chat.outbox.batch-size:50}") int batchSize) {
        this.outbox = outbox;
        this.rabbit = rabbit;
        this.metrics = metrics;
        this.tx = new TransactionTemplate(transactionManager);
        this.enabled = enabled;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${chat.outbox.poll-interval-ms:500}")
    public void scheduledRun() {
        if (enabled) {
            publishPending();
        }
    }

    /**
     * Called right after a message commits so live delivery does not wait for the next poll.
     * The scheduled poll stays as the safety net (broker down, crash between commit and nudge).
     */
    public void nudge() {
        if (enabled && nudgeQueued.compareAndSet(false, true)) {
            nudger.execute(() -> {
                nudgeQueued.set(false);
                publishPending();
            });
        }
    }

    /** Publishes due events. Returns how many were confirmed by the broker. */
    public synchronized int publishPending() {
        List<OutboxEvent> batch = outbox.findDue(Instant.now(), PageRequest.of(0, batchSize));
        int published = 0;
        for (OutboxEvent event : batch) {
            try {
                sendAndAwaitConfirm(event);
            } catch (Exception ex) {
                recordFailure(event, ex);
                break; // keep order: never publish later events before this one succeeds
            }
            markPublished(event);
            metrics.outboxPublished();
            published++;
        }
        return published;
    }

    private void sendAndAwaitConfirm(OutboxEvent event) throws Exception {
        CorrelationData correlation = new CorrelationData(event.getEventId().toString());
        // Fanout exchange: the routing key is ignored. The String is sent as a persistent text message.
        rabbit.convertAndSend(RabbitConfig.EVENTS_EXCHANGE, "", event.getPayload(), correlation);
        CorrelationData.Confirm confirm = correlation.getFuture().get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (!confirm.isAck()) {
            throw new IllegalStateException("Broker negatively acknowledged the event: " + confirm.getReason());
        }
    }

    private void markPublished(OutboxEvent event) {
        tx.executeWithoutResult(status -> outbox.findById(event.getEventId())
                .ifPresent(e -> e.markPublished(Instant.now())));
    }

    private void recordFailure(OutboxEvent event, Exception ex) {
        metrics.outboxFailure();
        int attemptsAfter = event.getAttempts() + 1;
        long backoffSeconds = Math.min(30L, 1L << Math.min(attemptsAfter, 5));
        Instant next = Instant.now().plus(Duration.ofSeconds(backoffSeconds));
        tx.executeWithoutResult(status -> outbox.findById(event.getEventId())
                .ifPresent(e -> e.markFailed(next)));
        log.warn("Outbox event {} not published (attempt {}), retrying in {}s: {}",
                event.getEventId(), attemptsAfter, backoffSeconds, ex.toString());
    }
}
