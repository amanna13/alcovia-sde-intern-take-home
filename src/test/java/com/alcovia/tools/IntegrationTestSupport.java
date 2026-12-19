package com.alcovia.tools;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "alcovia.store-dir=target/test-store",
        "alcovia.data-dir=data"
})
@AutoConfigureMockMvc
public abstract class IntegrationTestSupport {

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper mapper;

    @BeforeEach
    void resetStoreBeforeEachTest() throws Exception {
        mockMvc.perform(post("/reset")).andExpect(status().isOk());
    }

    protected JsonNode invoke(String tool, String callerId, String role, Map<String, Object> args) throws Exception {
        return invoke(tool, callerId, role, args, null);
    }

    protected JsonNode invoke(String tool, String callerId, String role, Map<String, Object> args, String idempotencyKey) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("caller_id", callerId);
        body.put("role", role);
        body.put("args", args == null ? Map.of() : args);
        MockHttpServletRequestBuilder request = post("/tools/" + tool)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body));
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        MvcResult result = mockMvc.perform(request).andExpect(status().isOk()).andReturn();
        return mapper.readTree(result.getResponse().getContentAsString());
    }

    protected JsonNode invokeRaw(String tool, String rawJson, String idempotencyKey) throws Exception {
        MockHttpServletRequestBuilder request = post("/tools/" + tool)
                .contentType(MediaType.APPLICATION_JSON)
                .content(rawJson);
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        MvcResult result = mockMvc.perform(request).andExpect(status().isOk()).andReturn();
        return mapper.readTree(result.getResponse().getContentAsString());
    }

    protected JsonNode data(JsonNode response) {
        assertTrue(response.path("ok").asBoolean(), "Expected ok=true but got: " + response);
        return response.path("data");
    }

    protected void assertError(JsonNode response, String expectedCode) {
        assertFalse(response.path("ok").asBoolean(), "Expected ok=false but got: " + response);
        assertEquals(expectedCode, response.path("error").path("code").asString(), "Response: " + response);
        assertFalse(response.path("error").path("message").asString().isBlank());
        assertTrue(response.path("data").isMissingNode() || response.path("data").isNull());
    }

    protected Map<String, Object> args(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }
}
