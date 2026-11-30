package com.example.realtime.config;

import java.util.Map;
import java.util.UUID;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.FanoutExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Fan-out: Chat Core publishes every MessageCreated event once to the "chat.events" exchange; each
 * gateway instance owns a private queue bound to it, so every instance can push the event to the
 * sockets it holds. The queue is exclusive + auto-delete: if a gateway dies, its queue disappears
 * (clients recover missed messages through the history/sync API when they reconnect).
 * Events that cannot be processed after retries are dead-lettered to "chat.events.dlq".
 */
@Configuration
public class RabbitTopologyConfig {

    public static final String EVENTS_EXCHANGE = "chat.events";
    public static final String DEAD_LETTER_EXCHANGE = "chat.events.dlx";
    public static final String DEAD_LETTER_QUEUE = "chat.events.dlq";

    @Bean
    public FanoutExchange chatEventsExchange() {
        return new FanoutExchange(EVENTS_EXCHANGE, true, false);
    }

    @Bean
    public FanoutExchange deadLetterExchange() {
        return new FanoutExchange(DEAD_LETTER_EXCHANGE, true, false);
    }

    @Bean
    public Queue deadLetterQueue() {
        return new Queue(DEAD_LETTER_QUEUE, true);
    }

    @Bean
    public Binding deadLetterBinding(Queue deadLetterQueue, FanoutExchange deadLetterExchange) {
        return BindingBuilder.bind(deadLetterQueue).to(deadLetterExchange);
    }

    @Bean
    public Queue gatewayEventsQueue() {
        String name = "chat.gateway." + UUID.randomUUID();
        return new Queue(name, false, true, true, Map.of("x-dead-letter-exchange", DEAD_LETTER_EXCHANGE));
    }

    @Bean
    public Binding gatewayEventsBinding(Queue gatewayEventsQueue, FanoutExchange chatEventsExchange) {
        return BindingBuilder.bind(gatewayEventsQueue).to(chatEventsExchange);
    }
}
