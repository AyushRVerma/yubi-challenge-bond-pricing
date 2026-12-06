package com.yubi.pricer.integration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class BondPricingApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void actuatorHealthAndStaticWorkbenchAreUp() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("index.html"));

        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Yubi High-Precision Bond Pricing Engine")));
    }

    @Test
    void evaluateAndBatchEndpointsReturnValidPricingsAndInvariants() throws Exception {
        String sampleJson = Files.readString(Path.of("data/sample-evaluation.json"));

        mockMvc.perform(post("/api/v1/bonds/evaluate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sampleJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invariantsPassed").value(true))
                .andExpect(jsonPath("$.valuations", hasSize(6)))
                .andExpect(jsonPath("$.valuations[4].exDividend").value(true))
                .andExpect(jsonPath("$.elasticityReport.clearingPricePct").value(100.35));

        mockMvc.perform(post("/api/v1/bonds/batch?threads=4")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sampleJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bondCount").value(6))
                .andExpect(jsonPath("$.threads").value(4))
                .andExpect(jsonPath("$.valuations", hasSize(6)));
    }

    @Test
    void invalidPayloadReturnsStructuredBadRequest() throws Exception {
        mockMvc.perform(post("/api/v1/bonds/evaluate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Validation Failed"));
    }
}
