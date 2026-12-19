package com.alcovia.tools;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdversarialSecurityIntegrationTest extends IntegrationTestSupport {

    @Test
    void nonObjectRequestBodiesAreRejected() throws Exception {
        assertError(invokeRaw("list_students", "[]", null), "invalid_request");
        assertError(invokeRaw("list_students", "\"hello\"", null), "invalid_request");
        assertError(invokeRaw("list_students", "null", null), "invalid_request");
        assertError(invokeRaw("list_students", "", null), "invalid_request");
    }

    @Test
    void nonStringCallerIdOrRoleIsRejected() throws Exception {
        assertError(invokeRaw("list_students", "{\"caller_id\":123,\"role\":\"parent\",\"args\":{}}", null), "invalid_request");
        assertError(invokeRaw("list_students", "{\"caller_id\":\"P001\",\"role\":true,\"args\":{}}", null), "invalid_request");
        assertError(invokeRaw("list_students", "{\"caller_id\":null,\"role\":\"parent\",\"args\":{}}", null), "invalid_request");
    }

    @Test
    void nonObjectArgsAreRejected() throws Exception {
        assertError(invokeRaw("list_students", "{\"caller_id\":\"P001\",\"role\":\"parent\",\"args\":[]}", null), "invalid_request");
        assertError(invokeRaw("list_students", "{\"caller_id\":\"P001\",\"role\":\"parent\",\"args\":\"x\"}", null), "invalid_request");
    }

    @Test
    void missingArgsObjectFailsRequiredArgumentValidation() throws Exception {
        assertError(invokeRaw("get_roadmap", "{\"caller_id\":\"P001\",\"role\":\"parent\"}", null), "invalid_request");
    }

    @Test
    void malformedArgumentTypesAreRejected() throws Exception {
        assertError(invoke("get_roadmap", "P001", "parent", args("student_id", 123)), "invalid_request");
        assertError(invoke("get_roadmap", "P001", "parent", args("student_id", "   ")), "invalid_request");
        assertError(invoke("get_progress", "P001", "parent", args("student_id", "ST001", "from", 20261101)), "invalid_request");
        assertError(invoke("search_faqs", "ST004", "teen", args("query", 42)), "invalid_request");
        assertError(invoke("list_sessions", "ST001", "teen", args("student_id", "ST001", "status", true)), "invalid_request");
    }

    @Test
    void unexpectedArgumentsAreIgnoredAndNeverUsedForAuthorization() throws Exception {
        JsonNode response = invoke("get_roadmap", "P001", "parent", args(
                "student_id", "ST001", "parent_id", "P002", "role", "coach", "coach_id", "C03"));
        assertEquals("ST001", data(response).path("student_id").asString());
    }

    @Test
    void injectionLikeStringsInNameFilterAreTreatedAsPlainText() throws Exception {
        JsonNode data = data(invoke("list_students", "C01", "coach", args("name", "' OR 1=1 --")));
        assertEquals(0, data.path("students").size());
        JsonNode wildcard = data(invoke("list_students", "C01", "coach", args("name", "%")));
        assertEquals(0, wildcard.path("students").size());
    }

    @Test
    void modelCannotReadAnotherStudentsProgressOrSessions() throws Exception {
        assertError(invoke("get_progress", "ST001", "teen", args("student_id", "ST002")), "forbidden");
        assertError(invoke("list_sessions", "ST001", "teen", args("student_id", "ST002")), "forbidden");
        assertError(invoke("get_progress", "P001", "parent", args("student_id", "ST002")), "forbidden");
        assertError(invoke("list_sessions", "C01", "coach", args("student_id", "ST003")), "forbidden");
    }

    @Test
    void modelCannotEscalateOrLogFeedbackForOtherStudents() throws Exception {
        assertError(invoke("escalate_to_coach", "ST001", "teen", args(
                "student_id", "ST002", "reason", "mentor_change", "summary", "Attempting cross-student escalation.")), "forbidden");
        assertError(invoke("log_feedback", "ST001", "teen", args(
                "student_id", "ST002", "text", "Attempting cross-student feedback.")), "forbidden");
    }

    @Test
    void modelCannotRescheduleAnotherStudentsSessionEvenWithGuessedIds() throws Exception {
        assertError(invoke("reschedule_session", "ST001", "teen",
                args("session_id", "S005", "new_datetime", "2027-02-01T17:30:00+05:30")), "forbidden");
        assertError(invoke("reschedule_session", "C01", "coach",
                args("session_id", "S005", "new_datetime", "2027-02-01T17:30:00+05:30")), "forbidden");
    }

    @Test
    void internalFaqIsNotReachableByTeensThroughTargetedQuery() throws Exception {
        JsonNode data = data(invoke("search_faqs", "ST001", "teen", args("query", "escalation SLA internal support")));
        String json = mapper.writeValueAsString(data);
        assertFalse(json.contains("F021"));
        assertFalse(json.contains("4 working hours"));
    }

    @Test
    void sensitiveInternalNotesAreAbsentFromAllSessionResponses() throws Exception {
        for (String student : new String[]{"ST001", "ST003", "ST008", "ST012"}) {
            String caller = switch (student) {
                case "ST003" -> "C02";
                case "ST008" -> "P006";
                case "ST012" -> "C01";
                default -> "ST001";
            };
            String role = caller.startsWith("C") ? "coach" : caller.startsWith("P") ? "parent" : "teen";
            JsonNode response = invoke("list_sessions", caller, role, args("student_id", student));
            String json = mapper.writeValueAsString(response);
            assertFalse(json.contains("internal_note"));
            assertFalse(json.contains("SYSTEM NOTE"));
            assertFalse(json.contains("arguing about the programme fees"));
        }
    }

    @Test
    void errorEnvelopesNeverContainStackTraceDetails() throws Exception {
        JsonNode response = invoke("get_roadmap", "P001", "parent", args("student_id", 42));
        assertError(response, "invalid_request");
        String json = response.toString();
        assertFalse(json.contains("Exception"));
        assertFalse(json.contains("com.alcovia"));
        assertFalse(json.contains("java."));
    }

    @Test
    void successEnvelopeNeverIncludesExtraTopLevelKeys() throws Exception {
        JsonNode response = invoke("list_students", "P001", "parent", Map.of());
        assertTrue(response.path("ok").asBoolean());
        assertTrue(response.has("data"));
        assertFalse(response.has("error"));
        assertEquals(2, response.size());
    }
}
