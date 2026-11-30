package com.example.chatcore.web;

import com.example.chatcore.repository.OutboxEventRepository;
import com.example.chatcore.service.ChatMetrics;
import com.example.chatcore.service.ChatMetrics.Snapshot;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Metrics snapshot for the dashboard. Any authenticated user may read it in this local demo;
 * a production system would restrict it to an admin role.
 */
@RestController
@RequestMapping("/api/admin")
public class AdminMetricsController {

    private final ChatMetrics metrics;
    private final OutboxEventRepository outbox;

    public AdminMetricsController(ChatMetrics metrics, OutboxEventRepository outbox) {
        this.metrics = metrics;
        this.outbox = outbox;
    }

    @GetMapping("/metrics")
    public Snapshot metrics() {
        return metrics.snapshot(outbox.countByPublishedAtIsNull());
    }
}
