package com.example.chatcore.config;

import org.springframework.amqp.core.FanoutExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Chat Core only declares the exchange it publishes to. Each real-time gateway instance declares
 * (and binds) its own queue, so every instance receives every MessageCreated event.
 */
@Configuration
public class RabbitConfig {

    public static final String EVENTS_EXCHANGE = "chat.events";

    @Bean
    public FanoutExchange chatEventsExchange() {
        return new FanoutExchange(EVENTS_EXCHANGE, true, false);
    }
}
