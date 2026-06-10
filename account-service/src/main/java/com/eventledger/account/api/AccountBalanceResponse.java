package com.eventledger.account.api;

import java.math.BigDecimal;

public record AccountBalanceResponse(
        String accountId,
        BigDecimal balance,
        String currency
) {
}
