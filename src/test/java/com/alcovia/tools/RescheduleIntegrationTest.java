package com.alcovia.tools;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RescheduleIntegrationTest extends IntegrationTestSupport {

    private static final String NEW_TIME = "2026-12-28T17:30:00+05:30";

    @Test
    void reschedulesScheduledSessionSuccessfully() throws Exception {
        JsonNode data = data(invoke("reschedule_session", "P014", "parent",
                args("session_id", "S005", "new_datetime", NEW_TIME)));
        JsonNode session = data.path("session");
        assertEquals("S005", session.path("session_id").asString());
        assertEquals("ST014", session.path("student_id").asString());
        assertEquals("Nikhil Desai", session.path("mentor_name").asString());
        assertEquals(NEW_TIME, session.path("start").asString());
        assertEquals("scheduled", session.path("status").asString());
        assertEquals(45, session.path("duration_min").asInt());
        assertTrue(session.path("summary").isNull());
        assertFalse(session.has("internal_note"));
    }

    @Test
    void rescheduleIsReflectedInSubsequentSessionListing() throws Exception {
        data(invoke("reschedule_session", "ST014", "teen", args("session_id", "S005", "new_datetime", NEW_TIME)));
        JsonNode sessions = data(invoke("list_sessions", "ST014", "teen", args("student_id", "ST014", "status", "upcoming")));
        assertEquals(2, sessions.path("sessions").size());
        assertEquals("S067", sessions.path("sessions").get(0).path("session_id").asString());
        JsonNode s005 = sessions.path("sessions").get(1);
        assertEquals("S005", s005.path("session_id").asString());
        assertEquals(NEW_TIME, s005.path("start").asString());
    }

    @Test
    void rescheduledSessionCanBeMovedAgain() throws Exception {
        data(invoke("reschedule_session", "P014", "parent", args("session_id", "S005", "new_datetime", NEW_TIME)));
        JsonNode second = data(invoke("reschedule_session", "P014", "parent",
                args("session_id", "S005", "new_datetime", "2026-12-27T17:30:00+05:30")));
        assertEquals("2026-12-27T17:30:00+05:30", second.path("session").path("start").asString());
        // Other ST014 sessions untouched
        JsonNode sessions = data(invoke("list_sessions", "ST014", "teen", args("student_id", "ST014")));
        int count = sessions.path("sessions").size();
        assertEquals(5, count);
    }

    @Test
    void utcNewDatetimeIsStoredInApplicationTimezone() throws Exception {
        JsonNode data = data(invoke("reschedule_session", "P014", "parent",
                args("session_id", "S005", "new_datetime", "2026-12-28T12:00:00Z")));
        assertEquals("2026-12-28T17:30:00+05:30", data.path("session").path("start").asString());
    }

    @Test
    void completedSessionCannotBeRescheduled() throws Exception {
        assertError(invoke("reschedule_session", "P010", "parent",
                args("session_id", "S008", "new_datetime", "2027-02-01T17:30:00+05:30")), "invalid_request");
    }

    @Test
    void cancelledSessionCannotBeRescheduled() throws Exception {
        assertError(invoke("reschedule_session", "P005", "parent",
                args("session_id", "S009", "new_datetime", "2027-02-01T17:30:00+05:30")), "invalid_request");
    }

    @Test
    void pastSessionCannotBeRescheduledEvenIfStatusIsScheduled() throws Exception {
        assertError(invoke("reschedule_session", "P002", "parent",
                args("session_id", "S006", "new_datetime", "2027-02-01T17:30:00+05:30")), "invalid_request");
    }

    @Test
    void newDatetimeInThePastIsRejected() throws Exception {
        assertError(invoke("reschedule_session", "P001", "parent",
                args("session_id", "S001", "new_datetime", "2026-12-20T17:00:00+05:30")), "invalid_request");
        assertError(invoke("reschedule_session", "P001", "parent",
                args("session_id", "S001", "new_datetime", "2026-12-21T10:00:00+05:30")), "invalid_request");
    }

    @Test
    void ambiguousOrMalformedDatetimesAreRejected() throws Exception {
        assertError(invoke("reschedule_session", "P001", "parent",
                args("session_id", "S001", "new_datetime", "2027-02-01T17:30:00")), "invalid_request");
        assertError(invoke("reschedule_session", "P001", "parent",
                args("session_id", "S001", "new_datetime", "tomorrow at 5")), "invalid_request");
        assertError(invoke("reschedule_session", "P001", "parent",
                args("session_id", "S001", "new_datetime", 20270201)), "invalid_request");
        assertError(invoke("reschedule_session", "P001", "parent",
                args("session_id", "S001")), "invalid_request");
    }

    @Test
    void sameDatetimeIsANoOp() throws Exception {
        JsonNode data = data(invoke("reschedule_session", "P001", "parent",
                args("session_id", "S001", "new_datetime", "2026-12-22T18:00:00+05:30")));
        assertEquals("2026-12-22T18:00:00+05:30", data.path("session").path("start").asString());
        String log = java.nio.file.Files.readString(java.nio.file.Path.of("target/test-store/actions_log.jsonl"));
        assertTrue(log.contains("\"status\":\"noop\""));
        assertEquals(1, log.lines().count());
    }

    @Test
    void requiresTwelveHoursNotice() throws Exception {
        assertError(invoke("reschedule_session", "P001", "parent",
                args("session_id", "S001", "new_datetime", "2026-12-21T15:00:00+05:30")), "invalid_request");
    }

    @Test
    void rejectsWinterBreakDates() throws Exception {
        assertError(invoke("reschedule_session", "P001", "parent",
                args("session_id", "S001", "new_datetime", "2026-12-30T17:30:00+05:30")), "invalid_request");
        assertError(invoke("reschedule_session", "P001", "parent",
                args("session_id", "S001", "new_datetime", "2027-01-03T17:30:00+05:30")), "invalid_request");
        // 2027-01-04 is allowed
        data(invoke("reschedule_session", "P001", "parent",
                args("session_id", "S001", "new_datetime", "2027-01-04T17:30:00+05:30")));
    }

    @Test
    void rejectsConflictWithSameStudentsOtherSession() throws Exception {
        assertError(invoke("reschedule_session", "P001", "parent",
                args("session_id", "S001", "new_datetime", "2027-01-05T17:30:00+05:30")), "invalid_request");
    }

    @Test
    void rejectsConflictWithMentorsOtherSessionWithoutLeakingStudent() throws Exception {
        // S001's mentor is M01, who also mentors S044 (ST008) at 2026-12-27T17:00+05:30
        JsonNode response = invoke("reschedule_session", "P001", "parent",
                args("session_id", "S001", "new_datetime", "2026-12-27T17:15:00+05:30"));
        assertError(response, "invalid_request");
        assertFalse(response.toString().contains("ST008"));
        assertFalse(response.toString().contains("S044"));
    }

    @Test
    void unauthorizedCallerCannotRescheduleSomeoneElsesSession() throws Exception {
        assertError(invoke("reschedule_session", "P002", "parent",
                args("session_id", "S001", "new_datetime", "2027-02-01T17:30:00+05:30")), "forbidden");
        JsonNode sessions = data(invoke("list_sessions", "P001", "parent", args("student_id", "ST001")));
        assertEquals("2026-12-22T18:00:00+05:30", sessions.path("sessions").get(3).path("start").asString());
    }

    @Test
    void unknownSessionReturnsNotFound() throws Exception {
        assertError(invoke("reschedule_session", "P001", "parent",
                args("session_id", "S999", "new_datetime", "2027-02-01T17:30:00+05:30")), "not_found");
    }

    @Test
    void enforcesMonthlyRescheduleLimitOfThree() throws Exception {
        data(invoke("reschedule_session", "P001", "parent", args("session_id", "S001", "new_datetime", "2027-02-01T17:30:00+05:30")));
        data(invoke("reschedule_session", "P001", "parent", args("session_id", "S001", "new_datetime", "2027-02-02T17:30:00+05:30")));
        data(invoke("reschedule_session", "P001", "parent", args("session_id", "S001", "new_datetime", "2027-02-03T17:30:00+05:30")));
        assertError(invoke("reschedule_session", "P001", "parent",
                args("session_id", "S001", "new_datetime", "2027-02-04T17:30:00+05:30")), "forbidden");
    }

    @Test
    void coachCanRescheduleAssignedStudentsSession() throws Exception {
        JsonNode data = data(invoke("reschedule_session", "C02", "coach",
                args("session_id", "S005", "new_datetime", NEW_TIME)));
        assertEquals(NEW_TIME, data.path("session").path("start").asString());
        assertError(invoke("reschedule_session", "C02", "coach",
                args("session_id", "S001", "new_datetime", NEW_TIME)), "forbidden");
    }
}
