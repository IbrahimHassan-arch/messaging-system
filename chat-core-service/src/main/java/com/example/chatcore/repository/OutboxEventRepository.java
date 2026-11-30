package com.example.chatcore.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.chatcore.domain.OutboxEvent;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    /** Unpublished events whose retry time has come, oldest first. */
    @Query("select e from OutboxEvent e where e.publishedAt is null "
            + "and (e.nextAttemptAt is null or e.nextAttemptAt <= :now) "
            + "order by e.createdAt asc, e.eventId asc")
    List<OutboxEvent> findDue(@Param("now") Instant now, Pageable pageable);

    long countByPublishedAtIsNull();
}
