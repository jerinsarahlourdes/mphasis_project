package com.eventledger.gateway;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
public class EventGatewayService {

    private static final Logger logger = LoggerFactory.getLogger(EventGatewayService.class);

    private final EventRepository eventRepository;
    private final AccountServiceClient accountServiceClient;
    private final ObjectMapper objectMapper;
    private final Counter createdCounter;
    private final Counter duplicateCounter;

    public EventGatewayService(
            EventRepository eventRepository,
            AccountServiceClient accountServiceClient,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry
    ) {
        this.eventRepository = eventRepository;
        this.accountServiceClient = accountServiceClient;
        this.objectMapper = objectMapper;
        this.createdCounter = meterRegistry.counter("gateway.events.created");
        this.duplicateCounter = meterRegistry.counter("gateway.events.duplicate");
    }

    @Transactional
    public SubmissionResult submitEvent(EventRequest request) {
        return eventRepository.findByEventId(request.eventId())
                .map(entity -> {
                    duplicateCounter.increment();
                    logger.info("Duplicate event ignored eventId={}", request.eventId());
                    return new SubmissionResult(toResponse(entity, true), true);
                })
                .orElseGet(() -> createEvent(request));
    }

    @Transactional(readOnly = true)
    public EventResponse getEvent(String eventId) {
        return eventRepository.findByEventId(eventId)
                .map(entity -> toResponse(entity, false))
                .orElseThrow(() -> new EventNotFoundException(eventId));
    }

    @Transactional(readOnly = true)
    public List<EventResponse> listEvents(String accountId) {
        return eventRepository.findByAccountIdOrderByEventTimestampAscEventIdAsc(accountId)
                .stream()
                .map(entity -> toResponse(entity, false))
                .toList();
    }

    public AccountBalanceResponse getBalance(String accountId) {
        return accountServiceClient.getBalance(accountId);
    }

    public AccountDetailsResponse getAccount(String accountId) {
        return accountServiceClient.getAccount(accountId);
    }

    private SubmissionResult createEvent(EventRequest request) {
        accountServiceClient.applyTransaction(request);
        EventEntity entity = new EventEntity();
        entity.setEventId(request.eventId());
        entity.setAccountId(request.accountId());
        entity.setType(request.type());
        entity.setAmount(request.amount());
        entity.setCurrency(request.currency());
        entity.setEventTimestamp(request.eventTimestamp());
        entity.setMetadataJson(writeMetadata(request.metadata()));

        try {
            EventEntity saved = eventRepository.save(entity);
            createdCounter.increment();
            logger.info("Stored event eventId={} accountId={} type={} amount={}",
                    saved.getEventId(), saved.getAccountId(), saved.getType(), saved.getAmount());
            return new SubmissionResult(toResponse(saved, false), false);
        } catch (DataIntegrityViolationException exception) {
            duplicateCounter.increment();
            EventEntity existing = eventRepository.findByEventId(request.eventId())
                    .orElseThrow(() -> exception);
            return new SubmissionResult(toResponse(existing, true), true);
        }
    }

    private String writeMetadata(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(metadata);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("metadata could not be serialized", exception);
        }
    }

    private Map<String, Object> readMetadata(String metadataJson) {
        if (metadataJson == null || metadataJson.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(metadataJson, new TypeReference<>() {
            });
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Stored metadata could not be read", exception);
        }
    }

    private EventResponse toResponse(EventEntity entity, boolean duplicate) {
        return new EventResponse(
                entity.getEventId(),
                entity.getAccountId(),
                entity.getType(),
                entity.getAmount(),
                entity.getCurrency(),
                entity.getEventTimestamp(),
                readMetadata(entity.getMetadataJson()),
                duplicate
        );
    }

    public record SubmissionResult(EventResponse response, boolean duplicate) {
    }
}
