package com.eventledger.gateway;

import io.github.resilience4j.retry.Retry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.Map;

@Component
public class AccountServiceClient {

    private static final Logger logger = LoggerFactory.getLogger(AccountServiceClient.class);

    private final RestClient restClient;
    private final Retry retry;
    private final Counter retryCounter;
    private final Counter failureCounter;

    public AccountServiceClient(RestClient accountServiceRestClient, Retry accountServiceRetry, MeterRegistry meterRegistry) {
        this.restClient = accountServiceRestClient;
        this.retry = accountServiceRetry;
        this.retryCounter = meterRegistry.counter("gateway.account_service.retry");
        this.failureCounter = meterRegistry.counter("gateway.account_service.failure");
        this.retry.getEventPublisher().onRetry(event -> retryCounter.increment());
    }

    public void applyTransaction(EventRequest request) {
        try {
            Retry.decorateSupplier(retry, () -> restClient.post()
                    .uri("/accounts/{accountId}/transactions", request.accountId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "eventId", request.eventId(),
                            "accountId", request.accountId(),
                            "type", request.type(),
                            "amount", request.amount(),
                            "currency", request.currency(),
                            "eventTimestamp", request.eventTimestamp()
                    ))
                    .retrieve()
                    .toBodilessEntity()).get();
        } catch (RestClientResponseException | ResourceAccessException exception) {
            failureCounter.increment();
            logger.warn("Account Service transaction call failed after retries: {}", exception.getMessage());
            throw mapException(exception);
        }
    }

    public AccountBalanceResponse getBalance(String accountId) {
        try {
            return Retry.decorateSupplier(retry, () -> restClient.get()
                    .uri("/accounts/{accountId}/balance", accountId)
                    .retrieve()
                    .body(AccountBalanceResponse.class)).get();
        } catch (RestClientResponseException | ResourceAccessException exception) {
            failureCounter.increment();
            logger.warn("Account Service balance call failed after retries: {}", exception.getMessage());
            throw mapException(exception);
        }
    }

    public AccountDetailsResponse getAccount(String accountId) {
        try {
            return Retry.decorateSupplier(retry, () -> restClient.get()
                    .uri("/accounts/{accountId}", accountId)
                    .retrieve()
                    .body(AccountDetailsResponse.class)).get();
        } catch (RestClientResponseException | ResourceAccessException exception) {
            failureCounter.increment();
            logger.warn("Account Service account call failed after retries: {}", exception.getMessage());
            throw mapException(exception);
        }
    }

    private RuntimeException mapException(Exception exception) {
        if (exception instanceof RestClientResponseException responseException && !responseException.getStatusCode().is5xxServerError()) {
            return new DownstreamServiceException("Account Service returned an unexpected response", exception);
        }
        if (exception instanceof RestClientException) {
            return new AccountServiceUnavailableException("Account Service is unavailable", exception);
        }
        return new AccountServiceUnavailableException("Account Service is unavailable", exception);
    }
}
