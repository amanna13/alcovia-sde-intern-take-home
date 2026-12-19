package com.alcovia.tools;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class AuthorizationIntegrationTest extends IntegrationTestSupport {

    @Test
    void teenCanListOwnStudentOnly() throws Exception {
        JsonNode data = data(invoke("list_students", "ST001", "teen", Map.of()));
        assertEquals(1, data.path("students").size());
        assertEquals("ST001", data.path("students").get(0).path("student_id").asString());
    }

    @Test
    void teenCannotAccessAnotherStudentsRoadmap() throws Exception {
        assertError(invoke("get_roadmap", "ST001", "teen", args("student_id", "ST002")), "forbidden");
    }

    @Test
    void teenCanAccessOwnRoadmap() throws Exception {
        JsonNode data = data(invoke("get_roadmap", "ST001", "teen", args("student_id", "ST001")));
        assertEquals("ST001", data.path("student_id").asString());
        assertEquals(2, data.path("goals").size());
    }

    @Test
    void parentCanAccessLinkedStudent() throws Exception {
        JsonNode data = data(invoke("get_roadmap", "P001", "parent", args("student_id", "ST001")));
        assertEquals("ST001", data.path("student_id").asString());
    }

    @Test
    void parentCannotAccessUnlinkedStudent() throws Exception {
        assertError(invoke("get_roadmap", "P001", "parent", args("student_id", "ST002")), "forbidden");
    }

    @Test
    void parentWithMultipleStudentsSeesAllOfThem() throws Exception {
        JsonNode data = data(invoke("list_students", "P004", "parent", Map.of()));
        List<String> ids = data.path("students").values().stream().map(s -> s.path("student_id").asString()).toList();
        assertEquals(List.of("ST005", "ST006"), ids);
    }

    @Test
    void bothParentsOfSameStudentCanAccessThem() throws Exception {
        data(invoke("get_roadmap", "P006", "parent", args("student_id", "ST008")));
        data(invoke("get_roadmap", "P007", "parent", args("student_id", "ST008")));
    }

    @Test
    void coachCanAccessAssignedStudent() throws Exception {
        JsonNode data = data(invoke("list_students", "C01", "coach", Map.of()));
        List<String> ids = data.path("students").values().stream().map(s -> s.path("student_id").asString()).toList();
        assertEquals(List.of("ST001", "ST002", "ST005", "ST008", "ST012"), ids);
    }

    @Test
    void coachCannotAccessUnassignedStudent() throws Exception {
        assertError(invoke("get_roadmap", "C01", "coach", args("student_id", "ST003")), "forbidden");
    }

    @Test
    void unknownCallerIsRejected() throws Exception {
        assertError(invoke("list_students", "X999", "parent", Map.of()), "forbidden");
        assertError(invoke("list_students", "ST999", "teen", Map.of()), "forbidden");
        assertError(invoke("list_students", "C99", "coach", Map.of()), "forbidden");
    }

    @Test
    void roleMismatchIsRejected() throws Exception {
        assertError(invoke("list_students", "P001", "teen", Map.of()), "forbidden");
        assertError(invoke("list_students", "ST001", "parent", Map.of()), "forbidden");
        assertError(invoke("list_students", "ST001", "coach", Map.of()), "forbidden");
    }

    @Test
    void invalidOrManipulatedRoleIsRejected() throws Exception {
        assertError(invoke("list_students", "P001", "admin", Map.of()), "forbidden");
        assertError(invoke("list_students", "P001", "PARENT", Map.of()), "forbidden");
        assertError(invoke("list_students", "P001", "parent ", Map.of()), "forbidden");
    }

    @Test
    void missingCallerIdOrRoleIsInvalidRequest() throws Exception {
        assertError(invokeRaw("list_students", "{\"role\":\"parent\",\"args\":{}}", null), "invalid_request");
        assertError(invokeRaw("list_students", "{\"caller_id\":\"P001\",\"args\":{}}", null), "invalid_request");
        assertError(invokeRaw("list_students", "{\"caller_id\":\"\",\"role\":\"parent\",\"args\":{}}", null), "invalid_request");
        assertError(invokeRaw("list_students", "{\"caller_id\":\"P001\",\"role\":\"\",\"args\":{}}", null), "invalid_request");
    }

    @Test
    void unknownStudentReturnsNotFound() throws Exception {
        assertError(invoke("get_roadmap", "P001", "parent", args("student_id", "ST999")), "not_found");
        assertError(invoke("list_sessions", "ST001", "teen", args("student_id", "ST999")), "not_found");
        assertError(invoke("get_progress", "ST001", "teen", args("student_id", "ST999")), "not_found");
    }

    @Test
    void listStudentsOutputExcludesPrivateFields() throws Exception {
        JsonNode data = data(invoke("list_students", "C01", "coach", Map.of()));
        for (JsonNode student : data.path("students")) {
            assertFalse(student.has("phone"));
            assertFalse(student.has("parent_ids"));
            assertFalse(student.has("joined_on"));
            assertEquals(5, student.size());
        }
    }

    @Test
    void unauthorizedActionDoesNotCreateAuditRecord() throws Exception {
        assertError(invoke("log_feedback", "P001", "parent",
                args("student_id", "ST002", "text", "Unauthorized feedback")), "forbidden");
        assertError(invoke("escalate_to_coach", "P001", "parent",
                args("student_id", "ST002", "reason", "mentor_change", "summary", "Unauthorized escalation")), "forbidden");
        assertEquals(false, java.nio.file.Files.exists(java.nio.file.Path.of("target/test-store/actions_log.jsonl")));
    }
}
