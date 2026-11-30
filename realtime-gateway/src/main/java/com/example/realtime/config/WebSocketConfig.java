package com.example.realtime.config;

import com.example.realtime.ws.StompAuthChannelInterceptor;

import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

/**
 * Protocol B: STOMP over WebSocket.
 *   client -> server : SEND /app/chat.send        (stored by Chat Core, ack on /user/queue/acks)
 *   server -> client : MESSAGE /topic/conversations.{id}   (live delivery, fed by RabbitMQ)
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final StompAuthChannelInterceptor authInterceptor;

    public WebSocketConfig(StompAuthChannelInterceptor authInterceptor) {
        this.authInterceptor = authInterceptor;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // "*" is a local-demo shortcut (phones load the page from http://<laptop-ip>:8080 and the
        // gateway proxies the socket). Production: list the real origins explicitly.
        registry.addEndpoint("/ws").setAllowedOriginPatterns("*");
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.setApplicationDestinationPrefixes("/app");

        // Heartbeats let both sides notice dead connections (a phone that left the Wi-Fi).
        ThreadPoolTaskScheduler heartbeatScheduler = new ThreadPoolTaskScheduler();
        heartbeatScheduler.setPoolSize(1);
        heartbeatScheduler.setThreadNamePrefix("ws-heartbeat-");
        heartbeatScheduler.initialize();

        registry.enableSimpleBroker("/topic", "/queue")
                .setHeartbeatValue(new long[] {10_000, 10_000})
                .setTaskScheduler(heartbeatScheduler);
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(authInterceptor);
        // Handlers call Chat Core over HTTP (blocking), so allow many in parallel.
        registration.taskExecutor().corePoolSize(32).maxPoolSize(64);
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.setMessageSizeLimit(64 * 1024)        // reject oversized frames
                .setSendBufferSizeLimit(512 * 1024)       // drop a client that cannot keep up
                .setSendTimeLimit(15_000);                // ...or one that stalls
    }
}
