package com.example.chatcore.repository;

import java.util.Optional;
import java.util.UUID;

import com.example.chatcore.domain.Conversation;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ConversationRepository extends JpaRepository<Conversation, UUID> {

    Optional<Conversation> findByPrivateKey(String privateKey);
}
