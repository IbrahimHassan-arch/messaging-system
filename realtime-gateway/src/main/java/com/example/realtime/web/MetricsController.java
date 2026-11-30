package com.example.realtime.web;

import com.example.realtime.metrics.RealtimeMetrics;
import com.example.realtime.metrics.RealtimeMetrics.Snapshot;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Requires a valid JWT. (A production system would also require an admin role.) */
@RestController
@RequestMapping("/api/realtime")
public class MetricsController {

    private final RealtimeMetrics metrics;

    public MetricsController(RealtimeMetrics metrics) {
        this.metrics = metrics;
    }

    @GetMapping("/metrics")
    public Snapshot metrics() {
        return metrics.snapshot();
    }
}
