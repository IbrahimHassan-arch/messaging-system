package com.example.chatcore.repository;

import java.util.Optional;
import java.util.UUID;

import com.example.chatcore.domain.ConversationCounter;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ConversationCounterRepository extends JpaRepository<ConversationCounter, UUID> {

    /** SELECT ... FOR UPDATE: concurrent senders in the same conversation queue up here. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from ConversationCounter c where c.conversationId = :id")
    Optional<ConversationCounter> lockById(@Param("id") UUID id);
}
