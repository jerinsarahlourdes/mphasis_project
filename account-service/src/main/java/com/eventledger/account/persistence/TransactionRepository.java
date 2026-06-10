package com.eventledger.account.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TransactionRepository extends JpaRepository<TransactionEntity, Long> {

    Optional<TransactionEntity> findByEventId(String eventId);

    List<TransactionEntity> findByAccountIdOrderByEventTimestampAscEventIdAsc(String accountId);

    List<TransactionEntity> findTop10ByAccountIdOrderByEventTimestampDescEventIdDesc(String accountId);
}
