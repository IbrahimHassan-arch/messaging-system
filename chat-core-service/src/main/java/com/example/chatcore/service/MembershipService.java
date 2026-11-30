package com.example.chatcore.service;

import java.util.UUID;

import com.example.chatcore.repository.ConversationParticipantRepository;
import com.example.chatcore.repository.ConversationRepository;
import com.example.common.ApiException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Server-side authorization: every history read and every send goes through here. */
@Service
public class MembershipService {

    private final ConversationRepository conversations;
    private final ConversationParticipantRepository participants;

    public MembershipService(ConversationRepository conversations, ConversationParticipantRepository participants) {
        this.conversations = conversations;
        this.participants = participants;
    }

    public void requireActiveMember(UUID conversationId, UUID userId) {
        if (participants.existsByConversationIdAndUserIdAndLeftAtIsNull(conversationId, userId)) {
            return;
        }
        if (!conversations.existsById(conversationId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Conversation not found");
        }
        throw new ApiException(HttpStatus.FORBIDDEN, "You are not a participant of this conversation");
    }
}
