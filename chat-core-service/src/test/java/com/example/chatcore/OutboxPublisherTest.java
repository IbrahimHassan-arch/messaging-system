package com.example.chatcore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import java.util.UUID;

import com.example.chatcore.client.IdentityClient;
import com.example.chatcore.domain.OutboxEvent;
import com.example.chatcore.dto.ChatDtos.SendMessageRequest;
import com.example.chatcore.repository.OutboxEventRepository;
import com.example.chatcore.service.ConversationService;
import com.example.chatcore.service.MessageService;
import com.example.chatcore.service.OutboxPublisher;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The outbox publisher with a fake broker: confirmed events are marked published, failures are retried. */
@SpringBootTest(properties = "chat.outbox.enabled=false")
class OutboxPublisherTest {

    @Autowired
    ConversationService conversationService;
    @Autowired
    MessageService messageService;
    @Autowired
    OutboxPublisher publisher;
    @Autowired
    OutboxEventRepository outboxRepository;

    @MockitoBean
    IdentityClient identityClient;
    @MockitoBean
    RabbitTemplate rabbitTemplate;

    @BeforeEach
    void setUp() {
        when(identityClient.userExists(any(), any())).thenReturn(true);
        outboxRepository.deleteAll(); // start every test with an empty outbox (tests share the in-memory DB)
        Mockito.reset(rabbitTemplate);
        // a "healthy broker": every publish is acknowledged immediately
        doAnswer(inv -> {
            CorrelationData cd = inv.getArgument(3);
            cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(anyString(), anyString(), any(Object.class), any(CorrelationData.class));
    }

    private UUID sendOneMessage() {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        UUID conversationId = conversationService.createPrivate(alice, bob, "token").conversation().id();
        return messageService.send(alice, new SendMessageRequest(UUID.randomUUID(), conversationId, "hello"))
                .message().messageId();
    }

    @Test
    void confirmedEventIsMarkedPublished() {
        UUID messageId = sendOneMessage();

        int published = publisher.publishPending();

        assertThat(published).isEqualTo(1);
        OutboxEvent event = outboxRepository.findAll().stream()
                .filter(e -> e.getAggregateId().equals(messageId)).findFirst().orElseThrow();
        assertThat(event.getPublishedAt()).isNotNull();
        assertThat(outboxRepository.countByPublishedAtIsNull()).isZero();
    }

    @Test
    void brokerOutageKeepsTheEventAndSchedulesARetry() {
        UUID messageId = sendOneMessage();
        Mockito.reset(rabbitTemplate);
        doThrow(new AmqpConnectException(new RuntimeException("broker down")))
                .when(rabbitTemplate).convertAndSend(eq("chat.events"), eq(""), any(Object.class), any(CorrelationData.class));

        int published = publisher.publishPending();

        assertThat(published).isZero();
        OutboxEvent event = outboxRepository.findAll().stream()
                .filter(e -> e.getAggregateId().equals(messageId)).findFirst().orElseThrow();
        assertThat(event.getPublishedAt()).isNull();       // still safe in the database
        assertThat(event.getAttempts()).isEqualTo(1);
        assertThat(event.getNextAttemptAt()).isNotNull();   // retry is scheduled
    }
}
