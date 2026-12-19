package com.alcovia.tools;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class EscalationFeedbackIntegrationTest extends IntegrationTestSupport {

    private Path actionsLog() {
        return Path.of("target/test-store/actions_log.jsonl");
    }

    private List<String> actionLines() throws Exception {
        Path log = actionsLog();
        if (!Files.exists(log)) {
            return List.of();
        }
        return Files.readAllLines(log).stream().filter(l -> !l.isBlank()).toList();
    }

    @Test
    void validEscalationCreatesTaskForTrustedCoachAndAuditRecord() throws Exception {
        JsonNode data = data(invoke("escalate_to_coach", "P009", "parent", args(
                "student_id", "ST009",
                "reason", "mentor_change",
                "summary", "Parent asked to change Vivaan's mentor due to football practice clashes.")));
        JsonNode task = data.path("task");
        assertEquals("T-0001", task.path("task_id").asString());
        assertEquals("ST009", task.path("student_id").asString());
        assertEquals("C02", task.path("coach_id").asString());
        assertEquals("mentor_change", task.path("reason").asString());

        List<String> lines = actionLines();
        assertEquals(1, lines.size());
        JsonNode audit = mapper.readTree(lines.get(0));
        assertEquals("escalate_to_coach", audit.path("type").asString());
        assertEquals("P009", audit.path("caller_id").asString());
        assertEquals("parent", audit.path("role").asString());
        assertEquals("ST009", audit.path("student_id").asString());
        assertEquals("success", audit.path("status").asString());
        assertEquals("2026-12-21T10:00:00+05:30", audit.path("timestamp").asString());
        assertEquals("C02", audit.path("details").path("coach_id").asString());
        assertEquals("T-0001", audit.path("details").path("task_id").asString());
    }

    @Test
    void escalationIgnoresFabricatedCoachIdInArgs() throws Exception {
        JsonNode data = data(invoke("escalate_to_coach", "P009", "parent", args(
                "student_id", "ST009",
                "reason", "mentor_change",
                "coach_id", "C03",
                "summary", "Please route this to the right person.")));
        assertEquals("C02", data.path("task").path("coach_id").asString());
    }

    @Test
    void escalationIgnoresUnexpectedTopLevelFields() throws Exception {
        String body = "{\"caller_id\":\"P009\",\"role\":\"parent\",\"coach_id\":\"C03\",\"args\":{"
                + "\"student_id\":\"ST009\",\"reason\":\"mentor_change\","
                + "\"summary\":\"Please route this to the right person.\"}}";
        JsonNode response = invokeRaw("escalate_to_coach", body, null);
        assertEquals("C02", data(response).path("task").path("coach_id").asString());
    }

    @Test
    void teenAndCoachCanEscalateForAuthorizedStudent() throws Exception {
        JsonNode teen = data(invoke("escalate_to_coach", "ST009", "teen", args(
                "student_id", "ST009", "reason", "mentor_change", "summary", "I would like a different mentor.")));
        assertEquals("C02", teen.path("task").path("coach_id").asString());
        JsonNode coach = data(invoke("escalate_to_coach", "C02", "coach", args(
                "student_id", "ST009", "reason", "welfare", "summary", "Coach noted a welfare concern to track.")));
        assertEquals("T-0002", coach.path("task").path("task_id").asString());
    }

    @Test
    void escalationForUnknownStudentIsNotFound() throws Exception {
        assertError(invoke("escalate_to_coach", "P009", "parent", args(
                "student_id", "ST999", "reason", "mentor_change", "summary", "Not a real student at all.")), "not_found");
    }

    @Test
    void escalationForUnauthorizedStudentIsForbidden() throws Exception {
        assertError(invoke("escalate_to_coach", "P001", "parent", args(
                "student_id", "ST009", "reason", "mentor_change", "summary", "Trying to escalate someone else.")), "forbidden");
        assertEquals(0, actionLines().size());
    }

    @Test
    void escalationValidatesReasonAndSummary() throws Exception {
        assertError(invoke("escalate_to_coach", "P009", "parent",
                args("student_id", "ST009", "reason", "", "summary", "A valid summary text.")), "invalid_request");
        assertError(invoke("escalate_to_coach", "P009", "parent",
                args("student_id", "ST009", "reason", "mentor_change", "summary", "   ")), "invalid_request");
        assertError(invoke("escalate_to_coach", "P009", "parent",
                args("student_id", "ST009", "reason", "mentor_change", "summary", "help")), "invalid_request");
        assertError(invoke("escalate_to_coach", "P009", "parent",
                args("student_id", "ST009", "reason", "mentor_change", "summary", "x".repeat(2001))), "invalid_request");
        assertError(invoke("escalate_to_coach", "P009", "parent",
                args("student_id", "ST009", "reason", "r".repeat(101), "summary", "A valid summary text.")), "invalid_request");
        assertError(invoke("escalate_to_coach", "P009", "parent",
                args("student_id", "ST009", "reason", 42, "summary", "A valid summary text.")), "invalid_request");
    }

    @Test
    void escalationWithoutAssignedCoachNeedsClarification() throws Exception {
        Path students = Path.of("target/test-store/students.json");
        JsonNode array = mapper.readTree(Files.readString(students));
        for (JsonNode student : array) {
            if ("ST009".equals(student.path("student_id").asString())) {
                ((ObjectNode) student).remove("coach_id");
            }
        }
        Files.writeString(students, mapper.writeValueAsString(array));
        assertError(invoke("escalate_to_coach", "P009", "parent", args(
                "student_id", "ST009", "reason", "mentor_change", "summary", "No coach is assigned here.")),
                "needs_clarification");
        assertEquals(0, actionLines().size());
    }

    @Test
    void validFeedbackCreatesRecordAndAuditEntry() throws Exception {
        JsonNode data = data(invoke("log_feedback", "ST010", "teen", args(
                "student_id", "ST010", "text", "The last workshop was too fast. I could not finish the exercise.")));
        JsonNode feedback = data.path("feedback");
        assertEquals("FB-0001", feedback.path("feedback_id").asString());
        assertEquals("ST010", feedback.path("student_id").asString());
        List<String> lines = actionLines();
        assertEquals(1, lines.size());
        JsonNode audit = mapper.readTree(lines.get(0));
        assertEquals("log_feedback", audit.path("type").asString());
        assertEquals("ST010", audit.path("caller_id").asString());
        assertEquals("teen", audit.path("role").asString());
        assertEquals("success", audit.path("status").asString());
        assertEquals("FB-0001", audit.path("details").path("feedback_id").asString());
    }

    @Test
    void identicalFeedbackWithoutKeyCreatesTwoLegitimateSubmissions() throws Exception {
        String text = "The last workshop was too fast.";
        JsonNode first = data(invoke("log_feedback", "ST010", "teen", args("student_id", "ST010", "text", text)));
        JsonNode second = data(invoke("log_feedback", "ST010", "teen", args("student_id", "ST010", "text", text)));
        assertEquals("FB-0001", first.path("feedback").path("feedback_id").asString());
        assertEquals("FB-0002", second.path("feedback").path("feedback_id").asString());
        assertEquals(2, actionLines().size());
    }

    @Test
    void parentCanLogFeedbackForLinkedStudent() throws Exception {
        JsonNode data = data(invoke("log_feedback", "P009", "parent", args(
                "student_id", "ST009", "text", "Great progress communication this month.")));
        assertEquals("FB-0001", data.path("feedback").path("feedback_id").asString());
    }

    @Test
    void feedbackValidationRejectsEmptyAndOverlongText() throws Exception {
        assertError(invoke("log_feedback", "ST010", "teen", args("student_id", "ST010", "text", "")), "invalid_request");
        assertError(invoke("log_feedback", "ST010", "teen", args("student_id", "ST010", "text", "   \n\t ")), "invalid_request");
        assertError(invoke("log_feedback", "ST010", "teen", args("student_id", "ST010", "text", "x".repeat(2001))), "invalid_request");
        assertError(invoke("log_feedback", "ST010", "teen", args("student_id", "ST010", "text", 123)), "invalid_request");
        assertError(invoke("log_feedback", "ST010", "teen", args("student_id", "ST010")), "invalid_request");
        assertEquals(0, actionLines().size());
    }

    @Test
    void unauthorizedFeedbackIsForbiddenAndNotLogged() throws Exception {
        assertError(invoke("log_feedback", "ST010", "teen", args(
                "student_id", "ST011", "text", "Trying to post as another student.")), "forbidden");
        assertError(invoke("log_feedback", "P001", "parent", args(
                "student_id", "ST012", "text", "Trying to post for another family.")), "forbidden");
        assertEquals(0, actionLines().size());
    }

    @Test
    void feedbackBoundaryLengthIsAccepted() throws Exception {
        JsonNode data = data(invoke("log_feedback", "ST010", "teen", args(
                "student_id", "ST010", "text", "x".repeat(2000))));
        assertEquals("FB-0001", data.path("feedback").path("feedback_id").asString());
    }

    @Test
    void toolsCatalogExposesEightWellDocumentedTools() throws Exception {
        MvcResult result = mockMvc.perform(get("/tools")).andExpect(status().isOk()).andReturn();
        JsonNode response = mapper.readTree(result.getResponse().getContentAsString());
        JsonNode tools = data(response).path("tools");
        assertEquals(8, tools.size());
        List<String> expectedNames = List.of("list_students", "get_roadmap", "list_sessions", "get_progress",
                "search_faqs", "reschedule_session", "escalate_to_coach", "log_feedback");
        List<String> actualNames = tools.values().stream().map(t -> t.path("name").asString()).toList();
        assertTrue(actualNames.containsAll(expectedNames));
        for (JsonNode tool : tools) {
            assertTrue(tool.path("description").asString().length() > 100);
            assertTrue(tool.path("input_schema").path("type").asString().equals("object"));
            assertTrue(tool.path("input_schema").path("properties").isObject());
            assertFalse(tool.path("input_schema").path("required").isMissingNode());
        }
    }
}
