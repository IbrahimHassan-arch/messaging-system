package com.example.chatcore.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.example.chatcore.domain.ConversationParticipant;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ConversationParticipantRepository extends JpaRepository<ConversationParticipant, UUID> {

    List<ConversationParticipant> findByUserIdAndLeftAtIsNull(UUID userId);

    List<ConversationParticipant> findByConversationIdAndLeftAtIsNull(UUID conversationId);

    List<ConversationParticipant> findByConversationIdInAndLeftAtIsNull(Collection<UUID> conversationIds);

    boolean existsByConversationIdAndUserIdAndLeftAtIsNull(UUID conversationId, UUID userId);
}
