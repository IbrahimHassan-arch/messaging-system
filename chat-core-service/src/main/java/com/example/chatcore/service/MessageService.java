package com.example.chatcore.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.chatcore.domain.Conversation;
import com.example.chatcore.domain.ConversationCounter;
import com.example.chatcore.domain.Message;
import com.example.chatcore.domain.OutboxEvent;
import com.example.chatcore.dto.ChatDtos.HistoryResponse;
import com.example.chatcore.dto.ChatDtos.MessageCreatedEvent;
import com.example.chatcore.dto.ChatDtos.MessageResponse;
import com.example.chatcore.dto.ChatDtos.SendMessageRequest;
import com.example.chatcore.repository.ConversationCounterRepository;
import com.example.chatcore.repository.ConversationRepository;
import com.example.chatcore.repository.MessageRepository;
import com.example.chatcore.repository.OutboxEventRepository;
import com.example.common.ApiException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class MessageService {

    /** created = false means this was an idempotent retry of an already-stored message. */
    public record SendResult(MessageResponse message, boolean created) {
    }

    private final MembershipService membership;
    private final MessageRepository messages;
    private final ConversationRepository conversations;
    private final ConversationCounterRepository counters;
    private final OutboxEventRepository outbox;
    private final ObjectMapper objectMapper;
    private final ChatMetrics metrics;
    private final OutboxPublisher outboxPublisher;
    private final TransactionTemplate tx;

    public MessageService(MembershipService membership,
                          MessageRepository messages,
                          ConversationRepository conversations,
                          ConversationCounterRepository counters,
                          OutboxEventRepository outbox,
                          ObjectMapper objectMapper,
                          ChatMetrics metrics,
                          OutboxPublisher outboxPublisher,
                          PlatformTransactionManager transactionManager) {
        this.membership = membership;
        this.messages = messages;
        this.conversations = conversations;
        this.counters = counters;
        this.outbox = outbox;
        this.objectMapper = objectMapper;
        this.metrics = metrics;
        this.outboxPublisher = outboxPublisher;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /**
     * Stores one message exactly once. The sender is the authenticated user, never a request field.
     * The message and its outbox event are committed in ONE transaction; only after that commit does
     * the caller see "ACCEPTED".
     */
    public SendResult send(UUID senderId, SendMessageRequest request) {
        membership.requireActiveMember(request.conversationId(), senderId);
        long started = System.nanoTime();
        try {
            SendResult result = tx.execute(status -> persist(senderId, request));
            if (result.created()) {
                metrics.accepted();
            } else {
                metrics.duplicate();
            }
            return result;
        } catch (DataIntegrityViolationException e) {
            // Safety net: a UNIQUE constraint rejected a duplicate. Return the row that won.
            SendResult existing = messages.findBySenderIdAndClientMessageId(senderId, request.clientMessageId())
                    .filter(m -> m.getConversationId().equals(request.conversationId()))
                    .map(m -> new SendResult(MessageResponse.from(m), false))
                    .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT,
                            "clientMessageId was already used for a different conversation"));
            metrics.duplicate();
            return existing;
        } finally {
            metrics.recordPersist(System.nanoTime() - started);
        }
    }

    private SendResult persist(UUID senderId, SendMessageRequest request) {
        // 1) Lock the conversation's counter row: senders in this conversation now queue up,
        //    so sequence order is identical to commit order and a duplicate cannot slip past step 2.
        ConversationCounter counter = counters.lockById(request.conversationId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Conversation not found"));

        // 2) Idempotency: same sender + same clientMessageId means "return the stored message".
        Optional<Message> existing = messages.findBySenderIdAndClientMessageId(senderId, request.clientMessageId());
        if (existing.isPresent()) {
            Message m = existing.get();
            if (!m.getConversationId().equals(request.conversationId())) {
                throw new ApiException(HttpStatus.CONFLICT,
                        "clientMessageId was already used for a different conversation");
            }
            return new SendResult(MessageResponse.from(m), false);
        }

        // 3) Assign the next sequence number and store message + outbox event atomically.
        //    Timestamps are cut to microseconds (what the database stores), so a retry returns
        //    exactly the same createdAt as the first response.
        long next = counter.getLastSeq() + 1;
        counter.setLastSeq(next);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);

        Message saved = messages.saveAndFlush(Message.create(
                request.clientMessageId(), request.conversationId(), senderId, request.content(), next, now));

        UUID eventId = UUID.randomUUID();
        outbox.save(OutboxEvent.messageCreated(eventId, saved.getId(), toJson(MessageCreatedEvent.from(eventId, saved))));

        Conversation conversation = conversations.findById(request.conversationId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Conversation not found"));
        conversation.setLastMessageAt(now);

        // After the commit, push the event to RabbitMQ immediately (the periodic poll is only the safety net).
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    outboxPublisher.nudge();
                }
            });
        }

        return new SendResult(MessageResponse.from(saved), true);
    }

    @Transactional(readOnly = true)
    public HistoryResponse history(UUID userId, UUID conversationId, long after, int limit) {
        if (after < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "after must be >= 0");
        }
        if (limit < 1 || limit > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "limit must be between 1 and 100");
        }
        membership.requireActiveMember(conversationId, userId);

        List<Message> page = messages.findByConversationIdAndServerSequenceGreaterThanOrderByServerSequenceAsc(
                conversationId, after, PageRequest.of(0, limit + 1));
        boolean hasMore = page.size() > limit;
        List<Message> slice = hasMore ? page.subList(0, limit) : page;
        long nextAfter = slice.isEmpty() ? after : slice.get(slice.size() - 1).getServerSequence();

        return new HistoryResponse(slice.stream().map(MessageResponse::from).toList(), nextAfter, hasMore);
    }

    private String toJson(MessageCreatedEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize outbox event", e);
        }
    }
}
