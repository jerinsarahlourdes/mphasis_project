package com.eventledger.account.service;

import com.eventledger.account.api.AccountBalanceResponse;
import com.eventledger.account.api.AccountDetailsResponse;
import com.eventledger.account.api.ApplyTransactionRequest;
import com.eventledger.account.api.TransactionResponse;
import com.eventledger.account.domain.EventType;
import com.eventledger.account.persistence.TransactionEntity;
import com.eventledger.account.persistence.TransactionRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

@Service
public class AccountLedgerService {

    private static final Logger logger = LoggerFactory.getLogger(AccountLedgerService.class);

    private final TransactionRepository transactionRepository;
    private final Counter appliedCounter;
    private final Counter duplicateCounter;

    public AccountLedgerService(TransactionRepository transactionRepository, MeterRegistry meterRegistry) {
        this.transactionRepository = transactionRepository;
        this.appliedCounter = meterRegistry.counter("account.transactions.applied");
        this.duplicateCounter = meterRegistry.counter("account.transactions.duplicate");
    }

    @Transactional
    public TransactionResponse applyTransaction(ApplyTransactionRequest request, String traceId) {
        return transactionRepository.findByEventId(request.eventId())
                .map(existing -> {
                    duplicateCounter.increment();
                    logger.info("Duplicate transaction ignored for eventId={}", request.eventId());
                    return toResponse(existing, true);
                })
                .orElseGet(() -> createTransaction(request, traceId));
    }

    @Transactional(readOnly = true)
    public AccountBalanceResponse getBalance(String accountId) {
        List<TransactionEntity> transactions = transactionRepository.findByAccountIdOrderByEventTimestampAscEventIdAsc(accountId);
        BigDecimal balance = computeBalance(transactions);
        String currency = transactions.isEmpty() ? "USD" : transactions.getFirst().getCurrency();
        return new AccountBalanceResponse(accountId, balance, currency);
    }

    @Transactional(readOnly = true)
    public AccountDetailsResponse getAccountDetails(String accountId) {
        AccountBalanceResponse balance = getBalance(accountId);
        List<TransactionResponse> recentTransactions = transactionRepository
                .findTop10ByAccountIdOrderByEventTimestampDescEventIdDesc(accountId)
                .stream()
                .map(entity -> toResponse(entity, false))
                .toList();
        return new AccountDetailsResponse(accountId, balance.balance(), balance.currency(), recentTransactions);
    }

    private TransactionResponse createTransaction(ApplyTransactionRequest request, String traceId) {
        TransactionEntity entity = new TransactionEntity();
        entity.setEventId(request.eventId());
        entity.setAccountId(request.accountId());
        entity.setType(request.type());
        entity.setAmount(request.amount());
        entity.setCurrency(request.currency());
        entity.setEventTimestamp(request.eventTimestamp());
        entity.setTraceId(traceId);

        TransactionEntity saved = transactionRepository.save(entity);
        appliedCounter.increment();
        logger.info("Applied transaction eventId={} accountId={} amount={} type={}",
                saved.getEventId(), saved.getAccountId(), saved.getAmount(), saved.getType());
        return toResponse(saved, false);
    }

    private BigDecimal computeBalance(List<TransactionEntity> transactions) {
        return transactions.stream()
                .map(transaction -> transaction.getType() == EventType.CREDIT
                        ? transaction.getAmount()
                        : transaction.getAmount().negate())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private TransactionResponse toResponse(TransactionEntity entity, boolean duplicate) {
        return new TransactionResponse(
                entity.getEventId(),
                entity.getAccountId(),
                entity.getType(),
                entity.getAmount(),
                entity.getCurrency(),
                entity.getEventTimestamp(),
                duplicate
        );
    }
}
