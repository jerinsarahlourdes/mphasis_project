package com.eventledger.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "gateway.rate-limit.requests-per-window=1",
        "gateway.rate-limit.window=10m"
})
@AutoConfigureMockMvc
class GatewayRateLimitTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void rejectsSecondRequestWhenRateLimitIsExceeded() throws Exception {
        mockMvc.perform(get("/events/missing"))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/events/missing"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value("Rate limit exceeded"));
    }

    @Test
    void doesNotRateLimitActuatorEndpoints() throws Exception {
        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk());
    }
}