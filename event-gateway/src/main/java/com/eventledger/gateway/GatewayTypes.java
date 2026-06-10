package com.eventledger.gateway;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

enum EventType {
    CREDIT,
    DEBIT
}

record EventRequest(
        @NotBlank String eventId,
        @NotBlank String accountId,
        @NotNull EventType type,
        @NotNull @DecimalMin(value = "0.01") BigDecimal amount,
        @NotBlank String currency,
        @NotNull Instant eventTimestamp,
        Map<String, Object> metadata
) {
}

record EventResponse(
        String eventId,
        String accountId,
        EventType type,
        BigDecimal amount,
        String currency,
        Instant eventTimestamp,
        Map<String, Object> metadata,
        boolean duplicate
) {
}

record AccountBalanceResponse(
        String accountId,
        BigDecimal balance,
        String currency
) {
}

record AccountTransactionResponse(
        String eventId,
        String accountId,
        EventType type,
        BigDecimal amount,
        String currency,
        Instant eventTimestamp,
        boolean duplicate
) {
}

record AccountDetailsResponse(
        String accountId,
        BigDecimal balance,
        String currency,
        List<AccountTransactionResponse> recentTransactions
) {
}

record ErrorResponse(
        Instant timestamp,
        int status,
        String error,
        String message,
        String traceId
) {
}

class AccountServiceUnavailableException extends RuntimeException {
    AccountServiceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}

class DownstreamServiceException extends RuntimeException {
    DownstreamServiceException(String message, Throwable cause) {
        super(message, cause);
    }
}

class EventNotFoundException extends RuntimeException {
    EventNotFoundException(String eventId) {
        super("Event not found: " + eventId);
    }
}

class RateLimitExceededException extends RuntimeException {
    RateLimitExceededException() {
        super("Rate limit exceeded");
    }
}
