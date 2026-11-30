package com.example.apigateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * One public entry point (port 8080) in front of the private services:
 *   /api/auth, /api/users                      -> Identity Service
 *   /api/conversations, /api/messages, /api/admin -> Chat Core
 *   /api/realtime                              -> Real-time Gateway (HTTP metrics)
 *   /ws                                        -> Real-time Gateway (WebSocket / STOMP)
 * Everything else (/, /index.html, /app.js ...) is the static mobile web client.
 * The gateway does not validate tokens itself: every service verifies the JWT on its own
 * (defence in depth), the gateway only routes.
 */
@Configuration
public class GatewayRoutes {

    @Bean
    public RouteLocator routes(RouteLocatorBuilder builder,
                               @Value("${services.identity}") String identity,
                               @Value("${services.chat-core}") String chatCore,
                               @Value("${services.realtime-http}") String realtimeHttp,
                               @Value("${services.realtime-ws}") String realtimeWs) {
        return builder.routes()
                .route("identity", r -> r.path("/api/auth/**", "/api/users/**").uri(identity))
                .route("chat-core", r -> r.path("/api/conversations/**", "/api/messages/**", "/api/admin/**")
                        .uri(chatCore))
                .route("realtime-http", r -> r.path("/api/realtime/**").uri(realtimeHttp))
                .route("realtime-ws", r -> r.path("/ws", "/ws/**").uri(realtimeWs))
                .build();
    }
}
