package com.alcovia.tools.service;

import com.alcovia.tools.model.Caller;
import com.alcovia.tools.model.Meta;
import com.alcovia.tools.model.ProgressLog;
import com.alcovia.tools.model.Roadmap;
import com.alcovia.tools.model.Role;
import com.alcovia.tools.model.SessionRecord;
import com.alcovia.tools.model.Student;
import com.alcovia.tools.security.AuthorizationService;
import com.alcovia.tools.storage.DataStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReadToolsServiceTest {

    private DataStore store;
    private AuthorizationService auth;
    private ReadToolsService service;
    private final Caller teen = new Caller("ST001", Role.TEEN);

    @BeforeEach
    void setUp() {
        store = mock(DataStore.class);
        when(store.loadMeta()).thenReturn(new Meta("2026-12-21T10:00:00+05:30", "Asia/Kolkata", ""));
        Student student = new Student("ST001", "Ishaan Verma", 8, "C01", List.of("P001"), "active", "2026-04-12", null);
        when(store.findStudent("ST001")).thenReturn(Optional.of(student));
        auth = mock(AuthorizationService.class);
        when(auth.requireStudentAccess(any(), any())).thenReturn(student);
        FaqSearchService faqService = new FaqSearchService(store, new AppClock(store));
        service = new ReadToolsService(store, auth, faqService, new AppClock(store));
    }

    @Test
    void roadmapWithEmptyGoalsReturnsEmptyList() {
        when(store.findRoadmap("ST001")).thenReturn(Optional.of(new Roadmap("ST001", "2026-12-01", List.of())));
        Map<String, Object> data = service.getRoadmap(teen, Map.of("student_id", "ST001"));
        assertEquals(List.of(), data.get("goals"));
        assertEquals("ST001", data.get("student_id"));
    }

    @Test
    void roadmapWithNullGoalsReturnsEmptyList() {
        when(store.findRoadmap("ST001")).thenReturn(Optional.of(new Roadmap("ST001", "2026-12-01", null)));
        Map<String, Object> data = service.getRoadmap(teen, Map.of("student_id", "ST001"));
        assertEquals(List.of(), data.get("goals"));
    }

    @Test
    void missingRoadmapThrowsNotFound() {
        when(store.findRoadmap("ST001")).thenReturn(Optional.empty());
        var ex = assertThrows(RuntimeException.class, () -> service.getRoadmap(teen, Map.of("student_id", "ST001")));
        assertTrue(ex.getMessage().contains("Roadmap not found"));
    }

    @Test
    void sessionWithUnparseableStartIsSkipped() {
        when(store.findSessions()).thenReturn(List.of(
                new SessionRecord("S1", "ST001", "M1", "Mentor", "mentor_1on1", "not-a-date", 45, "scheduled", null, null),
                new SessionRecord("S2", "ST001", "M1", "Mentor", "mentor_1on1", "2026-12-22T18:00:00+05:30", 45, "scheduled", null, null)));
        Map<String, Object> data = service.listSessions(teen, Map.of("student_id", "ST001"));
        List<?> sessions = (List<?>) data.get("sessions");
        assertEquals(1, sessions.size());
        assertEquals("S2", ((Map<?, ?>) sessions.get(0)).get("session_id"));
    }

    @Test
    void progressWithUnparseableDateIsSkipped() {
        when(store.findProgressLogs()).thenReturn(List.of(
                new ProgressLog("L1", "ST001", "garbage", "text", "C01"),
                new ProgressLog("L2", "ST001", "17/12/2026", "text", "C01")));
        Map<String, Object> data = service.getProgress(teen, Map.of("student_id", "ST001"));
        List<?> entries = (List<?>) data.get("entries");
        assertEquals(1, entries.size());
        assertEquals("2026-12-17", ((Map<?, ?>) entries.get(0)).get("date"));
    }

    @Test
    void listStudentsFiltersByTrimmedName() {
        Student other = new Student("ST011", " aarav khanna ", 11, "C02", List.of("P011"), "active", "2026-04-30", null);
        when(auth.accessibleStudents(teen)).thenReturn(List.of(
                new Student("ST001", "Ishaan Verma", 8, "C01", List.of("P001"), "active", "2026-04-12", null), other));
        Map<String, Object> data = service.listStudents(teen, Map.of("name", "AARAV"));
        List<?> students = (List<?>) data.get("students");
        assertEquals(1, students.size());
        assertEquals("aarav khanna", ((Map<?, ?>) students.get(0)).get("name"));
    }
}
