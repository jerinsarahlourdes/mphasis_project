# Event Ledger

A two-service Java/Spring Boot take-home project for processing financial transaction events with idempotency, out-of-order tolerance, distributed trace propagation, structured logging, health checks, metrics, and gateway resiliency.

## Architecture

- `event-gateway`
  - Public-facing API
  - Stores submitted events in its own H2 database
  - Enforces idempotency on `eventId`
  - Lists events by `eventTimestamp`
  - Calls `account-service` synchronously over HTTP
  - Uses timeout plus retry with exponential backoff when calling the downstream service

- `account-service`
  - Internal account state service
  - Stores transactions in its own H2 database
  - Applies transactions idempotently on `eventId`
  - Computes balance as `sum(CREDIT) - sum(DEBIT)`

## Endpoints

### Event Gateway

- `POST /events`
- `GET /events/{id}`
- `GET /events?account={accountId}`
- `GET /accounts/{accountId}/balance`
- `GET /accounts/{accountId}`
- `GET /health`

### Account Service

- `POST /accounts/{accountId}/transactions`
- `GET /accounts/{accountId}/balance`
- `GET /accounts/{accountId}`
- `GET /health`

## Observability

- Structured JSON logs from both services
- Trace IDs generated at the gateway and propagated via `X-Trace-Id`
- Health endpoints on both services
- Prometheus metrics endpoints on both services at `/actuator/prometheus`
- Gateway rate limiting with a configurable per-window request cap
- Custom metrics exposed through Spring Boot Actuator, including:
  - `gateway.events.created`
  - `gateway.events.duplicate`
  - `gateway.account_service.retry`
  - `gateway.account_service.failure`
  - `account.transactions.applied`
  - `account.transactions.duplicate`

## Resiliency Choice

The gateway uses `timeout + retry with exponential backoff` for calls into `account-service`.

Why this choice:
- It is simple and appropriate for a small synchronous service boundary.
- It handles temporary slowdowns and transient downstream failures.
- It returns `503 Service Unavailable` instead of hanging when the downstream service stays unhealthy.
- It keeps the code readable for a take-home while still being production-relevant.

## Bonus Features Added

- Prometheus scraping support is available from both services through Spring Boot Actuator.
- The gateway enforces a small in-memory rate limit per client address and returns `429 Too Many Requests` when exceeded.
- Actuator and health endpoints are excluded from gateway rate limiting so observability stays available during traffic spikes.

## Isolated Local Development

This repository does not require you to install or switch your machine-wide Java or Maven versions.

Use the repo-local wrapper:

```bash
./mvnw test
```

`./mvnw` runs Maven inside Docker using `maven:3.9.9-eclipse-temurin-21`.

Prerequisites:
- Docker Desktop
- Docker Compose

## Run Tests

Run the full test suite:

```bash
./mvnw test
```

Run only the gateway module and its dependent module:

```bash
./mvnw -pl event-gateway -am test
```

## Run With Docker Compose

Build and start both services:

```bash
docker compose up --build
```

Services:
- Gateway: `http://localhost:8080`
- Account Service: `http://localhost:8081`

## Run Without Compose

Start the account service:

```bash
./mvnw -pl account-service spring-boot:run
```

Start the gateway in another terminal:

```bash
ACCOUNT_SERVICE_BASE_URL=http://localhost:8081 ./mvnw -pl event-gateway spring-boot:run
```

## Example Request

```bash
curl -X POST http://localhost:8080/events \
  -H 'Content-Type: application/json' \
  -d '{
    "eventId": "evt-001",
    "accountId": "acct-123",
    "type": "CREDIT",
    "amount": 150.00,
    "currency": "USD",
    "eventTimestamp": "2026-05-15T14:02:11Z",
    "metadata": {
      "source": "mainframe-batch",
      "batchId": "B-9042"
    }
  }'
```

## Notes

- Duplicate `eventId` submissions return the original event and do not change balance.
- Event listings are ordered by the original `eventTimestamp`, not arrival order.
- `GET /events/{id}` and `GET /events?account=...` work from the gateway’s local store even when the account service is unavailable.
- Balance queries return a clear `503` when the account service is unavailable.
