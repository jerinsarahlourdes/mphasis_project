package com.eventledger.gateway;

import com.eventledger.account.AccountServiceApplication;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class GatewayToAccountIntegrationTest {

    private static final ConfigurableApplicationContext ACCOUNT_CONTEXT = new SpringApplicationBuilder(AccountServiceApplication.class)
            .properties(
                    "server.port=0",
                    "spring.datasource.url=jdbc:h2:mem:account-it;DB_CLOSE_DELAY=-1;MODE=PostgreSQL"
            )
            .run();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EventRepository eventRepository;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String port = ACCOUNT_CONTEXT.getEnvironment().getProperty("local.server.port");
        registry.add("account.service.base-url", () -> "http://localhost:" + port);
    }

    @BeforeEach
    void setUp() {
        eventRepository.deleteAll();
    }

    @AfterAll
    static void afterAll() {
        ACCOUNT_CONTEXT.close();
    }

    @Test
    void exercisesFullGatewayToAccountFlow() throws Exception {
        mockMvc.perform(post("/events")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {
                                  "eventId": "evt-101",
                                  "accountId": "acct-int",
                                  "type": "CREDIT",
                                  "amount": 125.00,
                                  "currency": "USD",
                                  "eventTimestamp": "2026-05-15T14:02:11Z",
                                  "metadata": {
                                    "source": "integration-test"
                                  }
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.eventId").value("evt-101"));

        mockMvc.perform(get("/accounts/acct-int/balance"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(125.00));

        mockMvc.perform(get("/events/evt-101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value("evt-101"));
    }
}
