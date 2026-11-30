package com.example.chatcore.service;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.example.chatcore.client.IdentityClient;
import com.example.chatcore.domain.Conversation;
import com.example.chatcore.domain.ConversationCounter;
import com.example.chatcore.domain.ConversationParticipant;
import com.example.chatcore.domain.ParticipantRole;
import com.example.chatcore.dto.ChatDtos.ConversationResponse;
import com.example.chatcore.repository.ConversationCounterRepository;
import com.example.chatcore.repository.ConversationParticipantRepository;
import com.example.chatcore.repository.ConversationRepository;
import com.example.common.ApiException;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ConversationService {

    /** created = false means an existing private conversation was returned. */
    public record ConversationResult(ConversationResponse conversation, boolean created) {
    }

    private final ConversationRepository conversations;
    private final ConversationParticipantRepository participants;
    private final ConversationCounterRepository counters;
    private final IdentityClient identityClient;
    private final TransactionTemplate tx;

    public ConversationService(ConversationRepository conversations,
                               ConversationParticipantRepository participants,
                               ConversationCounterRepository counters,
                               IdentityClient identityClient,
                               PlatformTransactionManager transactionManager) {
        this.conversations = conversations;
        this.participants = participants;
        this.counters = counters;
        this.identityClient = identityClient;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public ConversationResult createPrivate(UUID me, UUID target, String bearerToken) {
        if (me.equals(target)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "You cannot start a private conversation with yourself");
        }
        requireUserExists(target, bearerToken);

        String key = privateKey(me, target);
        Optional<Conversation> existing = conversations.findByPrivateKey(key);
        if (existing.isPresent()) {
            return new ConversationResult(toResponse(existing.get()), false);
        }

        try {
            Conversation created = tx.execute(status -> {
                Conversation c = conversations.saveAndFlush(Conversation.privateChat(key, me));
                counters.save(new ConversationCounter(c.getId()));
                participants.save(ConversationParticipant.of(c.getId(), me, ParticipantRole.MEMBER));
                participants.save(ConversationParticipant.of(c.getId(), target, ParticipantRole.MEMBER));
                return c;
            });
            return new ConversationResult(toResponse(created), true);
        } catch (DataIntegrityViolationException e) {
            // Two requests raced to create the same private chat: the UNIQUE(private_key) rejected the loser.
            return conversations.findByPrivateKey(key)
                    .map(c -> new ConversationResult(toResponse(c), false))
                    .orElseThrow(() -> e);
        }
    }

    public ConversationResponse createGroup(UUID me, String name, List<UUID> memberIds, String bearerToken) {
        Set<UUID> members = new LinkedHashSet<>(memberIds);
        members.remove(me);
        if (members.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A group needs at least one other member");
        }
        for (UUID member : members) {
            requireUserExists(member, bearerToken);
        }

        Conversation created = tx.execute(status -> {
            Conversation c = conversations.saveAndFlush(Conversation.group(name.trim(), me));
            counters.save(new ConversationCounter(c.getId()));
            participants.save(ConversationParticipant.of(c.getId(), me, ParticipantRole.ADMIN));
            for (UUID member : members) {
                participants.save(ConversationParticipant.of(c.getId(), member, ParticipantRole.MEMBER));
            }
            return c;
        });
        return toResponse(created);
    }

    public List<ConversationResponse> listFor(UUID me) {
        List<UUID> ids = participants.findByUserIdAndLeftAtIsNull(me).stream()
                .map(ConversationParticipant::getConversationId)
                .toList();
        if (ids.isEmpty()) {
            return List.of();
        }

        Map<UUID, List<UUID>> membersByConversation = participants.findByConversationIdInAndLeftAtIsNull(ids).stream()
                .collect(Collectors.groupingBy(ConversationParticipant::getConversationId,
                        Collectors.mapping(ConversationParticipant::getUserId, Collectors.toList())));

        Comparator<Conversation> newestFirst = Comparator
                .comparing(Conversation::getLastMessageAt, Comparator.nullsLast(Comparator.<Instant>reverseOrder()))
                .thenComparing(Conversation::getCreatedAt, Comparator.reverseOrder());

        return conversations.findAllById(ids).stream()
                .sorted(newestFirst)
                .map(c -> ConversationResponse.from(c, membersByConversation.getOrDefault(c.getId(), List.of())))
                .toList();
    }

    private void requireUserExists(UUID userId, String bearerToken) {
        if (!identityClient.userExists(userId, bearerToken)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "User " + userId + " does not exist");
        }
    }

    private ConversationResponse toResponse(Conversation c) {
        List<UUID> memberIds = participants.findByConversationIdAndLeftAtIsNull(c.getId()).stream()
                .map(ConversationParticipant::getUserId)
                .toList();
        return ConversationResponse.from(c, memberIds);
    }

    /** Order-independent key, so A->B and B->A map to the same private conversation. */
    static String privateKey(UUID a, UUID b) {
        String x = a.toString();
        String y = b.toString();
        return x.compareTo(y) < 0 ? x + ":" + y : y + ":" + x;
    }
}
