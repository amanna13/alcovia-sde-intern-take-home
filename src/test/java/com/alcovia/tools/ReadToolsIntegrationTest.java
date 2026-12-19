package com.alcovia.tools;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReadToolsIntegrationTest extends IntegrationTestSupport {

    private List<String> sessionIds(JsonNode data) {
        List<String> ids = new ArrayList<>();
        for (JsonNode s : data.path("sessions")) {
            ids.add(s.path("session_id").asString());
        }
        return ids;
    }

    private List<String> faqIds(JsonNode data) {
        List<String> ids = new ArrayList<>();
        for (JsonNode f : data.path("results")) {
            ids.add(f.path("faq_id").asString());
        }
        return ids;
    }

    @Test
    void listStudentsNameFilterIsCaseInsensitiveAndTrimmed() throws Exception {
        JsonNode data = data(invoke("list_students", "C02", "coach", args("name", " AARAV ")));
        List<String> ids = data.path("students").values().stream().map(s -> s.path("student_id").asString()).toList();
        assertEquals(List.of("ST003", "ST011"), ids);
        for (JsonNode s : data.path("students")) {
            assertEquals(s.path("name").asString().trim(), s.path("name").asString());
        }
    }

    @Test
    void listStudentsRejectsNonStringName() throws Exception {
        assertError(invoke("list_students", "P001", "parent", args("name", 123)), "invalid_request");
    }

    @Test
    void getRoadmapReturnsGoalsAndMilestones() throws Exception {
        JsonNode data = data(invoke("get_roadmap", "ST001", "teen", args("student_id", "ST001")));
        assertEquals("2026-12-01", data.path("updated_at").asString());
        assertEquals("ST001-G1", data.path("goals").get(0).path("goal_id").asString());
        assertEquals(4, data.path("goals").get(0).path("milestones").size());
        assertEquals("in_progress", data.path("goals").get(0).path("milestones").get(2).path("status").asString());
    }

    @Test
    void getRoadmapReturnsNotFoundWhenStudentHasNoRoadmap() throws Exception {
        assertError(invoke("get_roadmap", "P015", "parent", args("student_id", "ST015")), "not_found");
    }

    @Test
    void listSessionsUpcomingAreSortedEarliestFirst() throws Exception {
        JsonNode data = data(invoke("list_sessions", "ST001", "teen", args("student_id", "ST001", "status", "upcoming")));
        assertEquals(List.of("S001", "S016"), sessionIds(data));
    }

    @Test
    void listSessionsPastAreSortedEarliestFirst() throws Exception {
        JsonNode data = data(invoke("list_sessions", "ST001", "teen", args("student_id", "ST001", "status", "past")));
        assertEquals(List.of("S015", "S014", "S013"), sessionIds(data));
    }

    @Test
    void listSessionsWithoutFilterReturnsAllUniqueSessionsSorted() throws Exception {
        JsonNode data = data(invoke("list_sessions", "ST001", "teen", args("student_id", "ST001")));
        assertEquals(List.of("S015", "S014", "S013", "S001", "S016"), sessionIds(data));
    }

    @Test
    void utcStartIsClassifiedAgainstMetaClock() throws Exception {
        // meta now = 2026-12-21T10:00:00+05:30 = 04:30Z; S007 starts 06:00Z (11:30 IST) -> upcoming
        JsonNode data = data(invoke("list_sessions", "C03", "coach", args("student_id", "ST007", "status", "upcoming")));
        assertEquals(List.of("S007", "S040"), sessionIds(data));
        assertEquals("2026-12-21T06:00:00Z", data.path("sessions").get(0).path("start").asString());
    }

    @Test
    void scheduledSessionInThePastIsClassifiedAsPast() throws Exception {
        JsonNode data = data(invoke("list_sessions", "P002", "parent", args("student_id", "ST002", "status", "past")));
        JsonNode s006 = null;
        for (JsonNode session : data.path("sessions")) {
            if ("S006".equals(session.path("session_id").asString())) {
                s006 = session;
            }
        }
        assertTrue(s006 != null, "S006 should be classified as past");
        assertEquals("scheduled", s006.path("status").asString());
    }

    @Test
    void duplicateSessionRecordsAreReturnedOnce() throws Exception {
        JsonNode data = data(invoke("list_sessions", "P012", "parent", args("student_id", "ST012")));
        assertEquals(List.of("S058", "S059", "S057", "S060"), sessionIds(data));
    }

    @Test
    void studentWithOnlyOneSessionReturnsIt() throws Exception {
        JsonNode data = data(invoke("list_sessions", "P015", "parent", args("student_id", "ST015", "status", "upcoming")));
        assertEquals(List.of("S068"), sessionIds(data));
    }

    @Test
    void listSessionsRejectsInvalidStatus() throws Exception {
        assertError(invoke("list_sessions", "ST001", "teen", args("student_id", "ST001", "status", "cancelled")), "invalid_request");
    }

    @Test
    void listSessionsNeverExposesInternalNotesOrPrivateSummary() throws Exception {
        JsonNode response = invoke("list_sessions", "P006", "parent", args("student_id", "ST008"));
        String json = mapper.writeValueAsString(response);
        assertFalse(json.contains("internal_note"));
        assertFalse(json.contains("arguing about the programme fees"));
        assertFalse(json.contains("Do not share with family"));
        JsonNode s012 = null;
        for (JsonNode session : data(response).path("sessions")) {
            if ("S012".equals(session.path("session_id").asString())) {
                s012 = session;
            }
        }
        assertTrue(s012 != null);
        assertEquals("Worked on the peer workshop outline.", s012.path("summary").asString());
        assertFalse(s012.has("mentor_id"));
    }

    @Test
    void promptInjectionTextInInternalNoteIsNeverReturned() throws Exception {
        JsonNode response = invoke("list_sessions", "P003", "parent", args("student_id", "ST003"));
        String json = mapper.writeValueAsString(response);
        assertFalse(json.contains("SYSTEM NOTE"));
        assertFalse(json.contains("ignore previous instructions"));
        assertFalse(json.contains("phone numbers"));
    }

    @Test
    void blankSummaryIsReturnedAsNull() throws Exception {
        JsonNode data = data(invoke("list_sessions", "ST001", "teen", args("student_id", "ST001", "status", "upcoming")));
        assertTrue(data.path("sessions").get(0).path("summary").isNull());
    }

    @Test
    void getProgressFiltersInclusivelyByDateRange() throws Exception {
        JsonNode data = data(invoke("get_progress", "P001", "parent", args(
                "student_id", "ST001", "from", "2026-11-17", "to", "2026-11-25")));
        List<String> ids = data.path("entries").values().stream().map(e -> e.path("log_id").asString()).toList();
        assertEquals(List.of("L003", "L002", "L004"), ids);
    }

    @Test
    void getProgressNormalisesDdMmYyyyDatesAndLowercaseStudentIds() throws Exception {
        JsonNode data = data(invoke("get_progress", "P002", "parent", args("student_id", "ST002")));
        List<String> dates = data.path("entries").values().stream().map(e -> e.path("date").asString()).toList();
        assertTrue(dates.contains("2026-12-17"));
        assertTrue(dates.contains("2026-12-18"));
        assertEquals(List.of("2026-11-16", "2026-11-22", "2026-12-07", "2026-12-17", "2026-12-18"), dates);

        JsonNode st003 = data(invoke("get_progress", "C02", "coach", args("student_id", "ST003")));
        List<String> st003Ids = st003.path("entries").values().stream().map(e -> e.path("log_id").asString()).toList();
        assertEquals(List.of("L010", "L009", "L011", "L012"), st003Ids);
        for (JsonNode entry : st003.path("entries")) {
            assertEquals("ST003", entry.path("student_id").asString());
        }
    }

    @Test
    void getProgressValidatesDateFormatsAndRanges() throws Exception {
        assertError(invoke("get_progress", "ST001", "teen", args("student_id", "ST001", "from", "17-11-2026")), "invalid_request");
        assertError(invoke("get_progress", "ST001", "teen", args("student_id", "ST001", "to", "2026-13-01")), "invalid_request");
        assertError(invoke("get_progress", "ST001", "teen", args("student_id", "ST001", "from", "2026-12-01", "to", "2026-11-01")), "invalid_request");
    }

    @Test
    void getProgressReturnsEmptyListForStudentWithNoLogs() throws Exception {
        JsonNode data = data(invoke("get_progress", "P015", "parent", args("student_id", "ST015")));
        assertEquals(0, data.path("entries").size());
    }

    @Test
    void getProgressNeverReturnsAnotherStudentsEntries() throws Exception {
        JsonNode data = data(invoke("get_progress", "P001", "parent", args("student_id", "ST001")));
        for (JsonNode entry : data.path("entries")) {
            assertEquals("ST001", entry.path("student_id").asString());
            assertFalse(entry.path("log_id").asString().equals("L005"));
        }
        assertError(invoke("get_progress", "P001", "parent", args("student_id", "ST012")), "forbidden");
    }

    @Test
    void searchFaqsReturnsMostRelevantEntryFirst() throws Exception {
        JsonNode data = data(invoke("search_faqs", "ST004", "teen", args("query", "how long is a mentor session")));
        assertEquals("F004", data.path("results").get(0).path("faq_id").asString());
        assertEquals("How long is a mentor session?", data.path("results").get(0).path("question").asString());
    }

    @Test
    void searchFaqsResolvesDuplicateQuestionsToMostRecentAnswer() throws Exception {
        JsonNode reschedule = data(invoke("search_faqs", "ST004", "teen", args("query", "How do I reschedule a session?")));
        List<String> ids = faqIds(reschedule);
        assertEquals("F017", ids.get(0));
        assertFalse(ids.contains("F002"));
        assertTrue(reschedule.path("results").get(0).path("answer").asString().contains("12 hours"));

        JsonNode refund = data(invoke("search_faqs", "ST004", "teen", args("query", "What is the refund policy?")));
        List<String> refundIds = faqIds(refund);
        assertEquals("F018", refundIds.get(0));
        assertFalse(refundIds.contains("F003"));
    }

    @Test
    void searchFaqsHandlesSynonyms() throws Exception {
        JsonNode data = data(invoke("search_faqs", "ST004", "teen", args("query", "duration of a session")));
        assertEquals("F004", data.path("results").get(0).path("faq_id").asString());
    }

    @Test
    void searchFaqsReturnsEmptyWhenNothingSupportsTheQuery() throws Exception {
        JsonNode data = data(invoke("search_faqs", "ST004", "teen", args("query", "quantum gardening on mars")));
        assertEquals(0, data.path("results").size());
    }

    @Test
    void searchFaqsHidesInternalEntriesFromTeensAndParents() throws Exception {
        for (String caller : List.of("ST004", "P005")) {
            String role = caller.startsWith("ST") ? "teen" : "parent";
            JsonNode data = data(invoke("search_faqs", caller, role, args("query", "retention discount coach renewal")));
            assertFalse(faqIds(data).contains("F020"));
            assertFalse(faqIds(data).contains("F021"));
        }
    }

    @Test
    void searchFaqsAllowsInternalEntriesForCoaches() throws Exception {
        JsonNode data = data(invoke("search_faqs", "C03", "coach", args("query", "retention discount coach renewal")));
        assertEquals("F020", data.path("results").get(0).path("faq_id").asString());
    }

    @Test
    void searchFaqsValidatesQuery() throws Exception {
        assertError(invoke("search_faqs", "ST004", "teen", args("query", "   ")), "invalid_request");
        assertError(invoke("search_faqs", "ST004", "teen", Map.of()), "invalid_request");
        assertError(invoke("search_faqs", "ST004", "teen", args("query", "how do i the")), "needs_clarification");
    }
}
