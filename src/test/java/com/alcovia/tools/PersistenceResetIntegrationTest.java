package com.alcovia.tools;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PersistenceResetIntegrationTest extends IntegrationTestSupport {

    private static final Path STORE = Path.of("target/test-store");

    private String s005Start() throws Exception {
        JsonNode sessions = data(invoke("list_sessions", "P014", "parent", args("student_id", "ST014")));
        for (JsonNode session : sessions.path("sessions")) {
            if ("S005".equals(session.path("session_id").asString())) {
                return session.path("start").asString();
            }
        }
        throw new AssertionError("S005 not found");
    }

    @Test
    void resetRestoresOriginalDatasetAfterReschedule() throws Exception {
        data(invoke("reschedule_session", "P014", "parent",
                args("session_id", "S005", "new_datetime", "2026-12-28T17:30:00+05:30")));
        assertEquals("2026-12-28T17:30:00+05:30", s005Start());

        mockMvc.perform(post("/reset")).andExpect(status().isOk());
        assertEquals("2026-12-29T16:30:00+05:30", s005Start());
    }

    @Test
    void resetClearsActionLogAndIdempotencyRecords() throws Exception {
        data(invoke("escalate_to_coach", "P009", "parent",
                args("student_id", "ST009", "reason", "mentor_change", "summary", "First escalation before reset."), "reset-key"));
        assertTrue(Files.exists(STORE.resolve("actions_log.jsonl")));
        assertTrue(Files.exists(STORE.resolve("idempotency.json")));

        mockMvc.perform(post("/reset")).andExpect(status().isOk());
        assertFalse(Files.exists(STORE.resolve("actions_log.jsonl")));
        assertFalse(Files.exists(STORE.resolve("idempotency.json")));

        JsonNode afterReset = data(invoke("escalate_to_coach", "P009", "parent",
                args("student_id", "ST009", "reason", "mentor_change", "summary", "First escalation before reset."), "reset-key"));
        assertEquals("T-0001", afterReset.path("task").path("task_id").asString());
        assertEquals(1, Files.readAllLines(STORE.resolve("actions_log.jsonl")).stream().filter(l -> !l.isBlank()).count());
    }

    @Test
    void resetIsRepeatableAndDeterministic() throws Exception {
        for (int i = 0; i < 3; i++) {
            MvcResult result = mockMvc.perform(post("/reset")).andExpect(status().isOk()).andReturn();
            JsonNode response = mapper.readTree(result.getResponse().getContentAsString());
            assertTrue(response.path("ok").asBoolean());
            assertTrue(data(response).path("reset").asBoolean());
        }
        assertEquals("2026-12-29T16:30:00+05:30", s005Start());
    }

    @Test
    void resetRecoversFromTamperedRuntimeStore() throws Exception {
        Path students = STORE.resolve("students.json");
        Files.writeString(students, "corrupt-not-json");
        mockMvc.perform(post("/reset")).andExpect(status().isOk());
        JsonNode studentsData = data(invoke("list_students", "P001", "parent", args()));
        assertEquals("ST001", studentsData.path("students").get(0).path("student_id").asString());
    }

    @Test
    void failedRescheduleDoesNotMutateSessionsOrLog() throws Exception {
        String before = Files.readString(STORE.resolve("sessions.json"));
        assertError(invoke("reschedule_session", "P010", "parent",
                args("session_id", "S008", "new_datetime", "2027-02-01T17:30:00+05:30")), "invalid_request");
        assertEquals(before, Files.readString(STORE.resolve("sessions.json")));
        assertFalse(Files.exists(STORE.resolve("actions_log.jsonl")));
    }

    @Test
    void rescheduleAuditEntryContainsBeforeAndAfterState() throws Exception {
        data(invoke("reschedule_session", "P014", "parent",
                args("session_id", "S005", "new_datetime", "2026-12-28T17:30:00+05:30"), "audit-key"));
        List<String> lines = Files.readAllLines(STORE.resolve("actions_log.jsonl")).stream().filter(l -> !l.isBlank()).toList();
        assertEquals(1, lines.size());
        JsonNode audit = mapper.readTree(lines.get(0));
        assertEquals("reschedule_session", audit.path("type").asString());
        assertEquals("P014", audit.path("caller_id").asString());
        assertEquals("parent", audit.path("role").asString());
        assertEquals("ST014", audit.path("student_id").asString());
        assertEquals("S005", audit.path("session_id").asString());
        assertEquals("success", audit.path("status").asString());
        assertEquals("audit-key", audit.path("idempotency_key").asString());
        assertEquals("2026-12-29T11:00:00Z", audit.path("details").path("previous_start").asString());
        assertEquals("2026-12-28T12:00:00Z", audit.path("details").path("new_start").asString());
    }

    @Test
    void replayOfNoOpRescheduleDoesNotDuplicateAudit() throws Exception {
        Map<String, Object> sameTime = args("session_id", "S001", "new_datetime", "2026-12-22T18:00:00+05:30");
        data(invoke("reschedule_session", "P001", "parent", sameTime, "noop-key"));
        JsonNode replay = data(invoke("reschedule_session", "P001", "parent", sameTime, "noop-key"));
        assertEquals("2026-12-22T18:00:00+05:30", replay.path("session").path("start").asString());
        assertEquals(1, Files.readAllLines(STORE.resolve("actions_log.jsonl")).stream().filter(l -> !l.isBlank()).count());
    }

    @Test
    void unknownToolReturnsNotFoundEnvelope() throws Exception {
        assertError(invoke("drop_tables", "P001", "parent", args()), "not_found");
        assertError(invoke("", "P001", "parent", args()), "not_found");
    }
}
