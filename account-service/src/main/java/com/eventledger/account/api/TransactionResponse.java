package com.eventledger.account.api;

import com.eventledger.account.domain.EventType;

import java.math.BigDecimal;
import java.time.Instant;

public record TransactionResponse(
        String eventId,
        String accountId,
        EventType type,
        BigDecimal amount,
        String currency,
        Instant eventTimestamp,
        boolean duplicate
) {
}
