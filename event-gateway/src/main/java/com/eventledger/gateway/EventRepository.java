package com.eventledger.gateway;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface EventRepository extends JpaRepository<EventEntity, Long> {
    Optional<EventEntity> findByEventId(String eventId);
    List<EventEntity> findByAccountIdOrderByEventTimestampAscEventIdAsc(String accountId);
}
