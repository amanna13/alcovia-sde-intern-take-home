package com.alcovia.tools;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SampleCallsIntegrationTest extends IntegrationTestSupport {

    @Test
    void allSampleCallsProduceExactExpectedResponses() throws Exception {
        JsonNode samples = mapper.readTree(Files.readString(Path.of("data", "sample_calls.json")));
        for (JsonNode sample : samples) {
            String tool = sample.path("tool").asString();
            JsonNode request = sample.path("request");
            MvcResult result = mockMvc.perform(post("/tools/" + tool)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode actual = mapper.readTree(result.getResponse().getContentAsString());
            assertEquals(sample.path("response"), actual, "Mismatch for sample tool " + tool);
        }
    }

    @Test
    void escalateAndFeedbackIdsAreUniqueAcrossSequentialCalls() throws Exception {
        JsonNode first = data(invoke("escalate_to_coach", "P009", "parent", args(
                "student_id", "ST009", "reason", "mentor_change", "summary", "Please change the mentor slot.")));
        JsonNode second = data(invoke("escalate_to_coach", "P009", "parent", args(
                "student_id", "ST009", "reason", "schedule", "summary", "Another scheduling concern here.")));
        assertEquals("T-0001", first.path("task").path("task_id").asString());
        assertEquals("T-0002", second.path("task").path("task_id").asString());

        JsonNode fb1 = data(invoke("log_feedback", "ST010", "teen", args("student_id", "ST010", "text", "First feedback")));
        JsonNode fb2 = data(invoke("log_feedback", "ST010", "teen", args("student_id", "ST010", "text", "First feedback")));
        assertEquals("FB-0001", fb1.path("feedback").path("feedback_id").asString());
        assertEquals("FB-0002", fb2.path("feedback").path("feedback_id").asString());
    }

    @Test
    void malformedJsonReturnsInvalidRequestWithoutStackTrace() throws Exception {
        MvcResult result = mockMvc.perform(post("/tools/list_students")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"caller_id\": "))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode response = mapper.readTree(result.getResponse().getContentAsString());
        assertError(response, "invalid_request");
        String body = result.getResponse().getContentAsString();
        assertEquals(false, body.contains("Exception"));
        assertEquals(false, body.contains("at com.alcovia"));
    }
}
