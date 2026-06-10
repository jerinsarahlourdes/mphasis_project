package com.eventledger.gateway;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class EventGatewayApplicationTests {

    private static MockWebServer mockWebServer;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EventRepository eventRepository;

    @BeforeAll
    static void beforeAll() throws Exception {
        mockWebServer = new MockWebServer();
        mockWebServer.start();
    }

    @AfterAll
    static void afterAll() throws Exception {
        mockWebServer.shutdown();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("account.service.base-url", () -> mockWebServer.url("/").toString());
        registry.add("account.service.connect-timeout", () -> "200ms");
        registry.add("account.service.read-timeout", () -> "200ms");
        registry.add("account.service.retry-attempts", () -> 3);
        registry.add("account.service.retry-backoff", () -> "50ms");
    }

    @BeforeEach
    void setUp() {
        eventRepository.deleteAll();
      drainRequests();
    }

    @Test
    void createsEventAndPropagatesTraceId() throws Exception {
      int startCount = mockWebServer.getRequestCount();
        mockWebServer.enqueue(new MockResponse().setResponseCode(201));

        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Trace-Id", "trace-abc")
                        .content("""
                                {
                                  "eventId": "evt-001",
                                  "accountId": "acct-123",
                                  "type": "CREDIT",
                                  "amount": 150.00,
                                  "currency": "USD",
                                  "eventTimestamp": "2026-05-15T14:02:11Z",
                                  "metadata": {
                                    "source": "mainframe-batch"
                                  }
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Trace-Id", "trace-abc"))
                .andExpect(jsonPath("$.duplicate").value(false));

        RecordedRequest recordedRequest = mockWebServer.takeRequest(1, TimeUnit.SECONDS);
        assertThat(recordedRequest).isNotNull();
        assertThat(recordedRequest.getHeader("X-Trace-Id")).isEqualTo("trace-abc");
        assertThat(recordedRequest.getPath()).isEqualTo("/accounts/acct-123/transactions");
        assertThat(mockWebServer.getRequestCount() - startCount).isEqualTo(1);
    }

    @Test
    void returnsExistingEventForDuplicateSubmissionWithoutCallingAccountServiceAgain() throws Exception {
      int startCount = mockWebServer.getRequestCount();
        mockWebServer.enqueue(new MockResponse().setResponseCode(201));

        String payload = """
                {
                  "eventId": "evt-001",
                  "accountId": "acct-123",
                  "type": "CREDIT",
                  "amount": 150.00,
                  "currency": "USD",
                  "eventTimestamp": "2026-05-15T14:02:11Z"
                }
                """;

        mockMvc.perform(post("/events").contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/events").contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(true));

        assertThat(mockWebServer.getRequestCount() - startCount).isEqualTo(1);
    }

    @Test
    void listsEventsInChronologicalOrder() throws Exception {
        mockWebServer.enqueue(new MockResponse().setResponseCode(201));
        mockWebServer.enqueue(new MockResponse().setResponseCode(201));

        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "eventId": "evt-002",
                                  "accountId": "acct-123",
                                  "type": "DEBIT",
                                  "amount": 40.00,
                                  "currency": "USD",
                                  "eventTimestamp": "2026-05-15T14:05:11Z"
                                }
                                """))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "eventId": "evt-001",
                                  "accountId": "acct-123",
                                  "type": "CREDIT",
                                  "amount": 150.00,
                                  "currency": "USD",
                                  "eventTimestamp": "2026-05-15T14:02:11Z"
                                }
                                """))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/events").param("account", "acct-123"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].eventId").value("evt-001"))
                .andExpect(jsonPath("$[1].eventId").value("evt-002"));
    }

    @Test
    void rejectsInvalidPayload() throws Exception {
        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "eventId": "evt-001",
                                  "accountId": "acct-123",
                                  "type": "UNKNOWN",
                                  "amount": 0,
                                  "currency": "USD",
                                  "eventTimestamp": "2026-05-15T14:02:11Z"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("type must be CREDIT or DEBIT"));
    }

    @Test
    void retriesAndReturns503WhenAccountServiceTimesOut() throws Exception {
      int startCount = mockWebServer.getRequestCount();
        mockWebServer.enqueue(new MockResponse().setBodyDelay(1, TimeUnit.SECONDS).setResponseCode(503));
        mockWebServer.enqueue(new MockResponse().setBodyDelay(1, TimeUnit.SECONDS).setResponseCode(503));
        mockWebServer.enqueue(new MockResponse().setBodyDelay(1, TimeUnit.SECONDS).setResponseCode(503));

        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "eventId": "evt-009",
                                  "accountId": "acct-123",
                                  "type": "CREDIT",
                                  "amount": 10.00,
                                  "currency": "USD",
                                  "eventTimestamp": "2026-05-15T14:02:11Z"
                                }
                                """))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("Account Service is unavailable"));

        assertThat(mockWebServer.getRequestCount() - startCount).isEqualTo(3);
    }

    @Test
    void returns503ForBalanceQueryWhenAccountServiceIsUnavailable() throws Exception {
        mockWebServer.enqueue(new MockResponse().setResponseCode(503));
        mockWebServer.enqueue(new MockResponse().setResponseCode(503));
        mockWebServer.enqueue(new MockResponse().setResponseCode(503));

        mockMvc.perform(get("/accounts/acct-123/balance"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("Account Service is unavailable"));
    }

    @Test
    void exposesPrometheusMetricsEndpoint() throws Exception {
        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("jvm_memory_used_bytes")));
    }

          private void drainRequests() {
            try {
              while (mockWebServer.takeRequest(10, TimeUnit.MILLISECONDS) != null) {
                // drain requests from previous tests so assertions read the current test only.
              }
            } catch (InterruptedException exception) {
              Thread.currentThread().interrupt();
              throw new IllegalStateException("Interrupted while draining mock server requests", exception);
            }
          }
}
