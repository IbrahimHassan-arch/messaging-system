package com.example.realtime.ws;

import com.example.realtime.metrics.RealtimeMetrics;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

/** Keeps the "who is connected" numbers current, including sockets that die without saying goodbye. */
@Component
public class SessionTracker {

    private static final Logger log = LoggerFactory.getLogger(SessionTracker.class);

    private final RealtimeMetrics metrics;

    public SessionTracker(RealtimeMetrics metrics) {
        this.metrics = metrics;
    }

    @EventListener
    public void onConnected(SessionConnectedEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        if (event.getUser() instanceof ChatPrincipal user && accessor.getSessionId() != null) {
            metrics.sessionOpened(accessor.getSessionId(), user.userId(), user.username());
            log.info("WebSocket connected: user={} session={}", user.userId(), accessor.getSessionId());
        }
    }

    @EventListener
    public void onDisconnect(SessionDisconnectEvent event) {
        metrics.sessionClosed(event.getSessionId());
        log.info("WebSocket closed: session={} status={}", event.getSessionId(), event.getCloseStatus());
    }
}
