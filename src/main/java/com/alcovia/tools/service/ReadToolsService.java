package com.alcovia.tools.service;

import com.alcovia.tools.error.ToolException;
import com.alcovia.tools.model.Caller;
import com.alcovia.tools.model.Faq;
import com.alcovia.tools.model.ProgressLog;
import com.alcovia.tools.model.Roadmap;
import com.alcovia.tools.model.SessionRecord;
import com.alcovia.tools.model.Student;
import com.alcovia.tools.security.AuthorizationService;
import com.alcovia.tools.storage.DataStore;
import com.alcovia.tools.util.Args;
import com.alcovia.tools.util.DateTimes;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Read-only tool implementations. Transport-independent so that a future LLM/MCP layer
 * can call the same methods directly.
 */
@Service
public class ReadToolsService {

    private final DataStore dataStore;
    private final AuthorizationService authorizationService;
    private final FaqSearchService faqSearchService;
    private final AppClock clock;

    public ReadToolsService(DataStore dataStore,
                            AuthorizationService authorizationService,
                            FaqSearchService faqSearchService,
                            AppClock clock) {
        this.dataStore = dataStore;
        this.authorizationService = authorizationService;
        this.faqSearchService = faqSearchService;
        this.clock = clock;
    }

    public Map<String, Object> listStudents(Caller caller, Map<String, Object> args) {
        String nameFilter = Args.trimmedOrNull(Args.optionalString(args, "name"));
        String needle = nameFilter == null ? null : nameFilter.toLowerCase(Locale.ROOT);
        List<Map<String, Object>> students = authorizationService.accessibleStudents(caller).stream()
                .filter(student -> needle == null || (student.name() != null
                        && student.name().trim().toLowerCase(Locale.ROOT).contains(needle)))
                .sorted(Comparator.comparing(Student::student_id))
                .map(Views::studentSummary)
                .toList();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("students", students);
        return data;
    }

    public Map<String, Object> getRoadmap(Caller caller, Map<String, Object> args) {
        String studentId = Args.requireString(args, "student_id");
        Student student = authorizationService.requireStudentAccess(caller, studentId);
        Roadmap roadmap = dataStore.findRoadmap(student.student_id())
                .orElseThrow(() -> ToolException.notFound("Roadmap not found for this student."));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("student_id", roadmap.student_id());
        data.put("updated_at", roadmap.updated_at());
        data.put("goals", roadmap.goals() == null ? List.of() : roadmap.goals());
        return data;
    }

    public Map<String, Object> listSessions(Caller caller, Map<String, Object> args) {
        String studentId = Args.requireString(args, "student_id");
        String statusFilter = Args.trimmedOrNull(Args.optionalString(args, "status"));
        if (statusFilter != null) {
            statusFilter = statusFilter.toLowerCase(Locale.ROOT);
            if (!statusFilter.equals("upcoming") && !statusFilter.equals("past")) {
                throw ToolException.invalidRequest("Argument 'status' must be 'upcoming' or 'past'.");
            }
        }
        Student student = authorizationService.requireStudentAccess(caller, studentId);
        Instant now = clock.now().toInstant();

        Map<String, SessionRecord> unique = new LinkedHashMap<>();
        for (SessionRecord session : dataStore.findSessions()) {
            if (session.student_id() != null && session.student_id().equals(student.student_id())) {
                unique.putIfAbsent(session.session_id(), session);
            }
        }

        List<SessionRecord> sessions = new ArrayList<>();
        for (SessionRecord session : unique.values()) {
            Instant start = parseInstantQuietly(session.start());
            if (start == null) {
                continue;
            }
            boolean upcoming = start.isAfter(now);
            if (statusFilter == null
                    || (statusFilter.equals("upcoming") && upcoming)
                    || (statusFilter.equals("past") && !upcoming)) {
                sessions.add(session);
            }
        }
        sessions.sort(Comparator.comparing((SessionRecord s) -> parseInstantQuietly(s.start()))
                .thenComparing(SessionRecord::session_id));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sessions", sessions.stream().map(Views::sessionView).toList());
        return data;
    }

    public Map<String, Object> getProgress(Caller caller, Map<String, Object> args) {
        String studentId = Args.requireString(args, "student_id");
        String fromRaw = Args.trimmedOrNull(Args.optionalString(args, "from"));
        String toRaw = Args.trimmedOrNull(Args.optionalString(args, "to"));
        LocalDate from = fromRaw == null ? null : DateTimes.parseIsoDateStrict(fromRaw, "from");
        LocalDate to = toRaw == null ? null : DateTimes.parseIsoDateStrict(toRaw, "to");
        if (from != null && to != null && from.isAfter(to)) {
            throw ToolException.invalidRequest("Argument 'from' must not be after 'to'.");
        }
        Student student = authorizationService.requireStudentAccess(caller, studentId);

        record Entry(ProgressLog log, LocalDate date) {
        }
        List<Entry> entries = new ArrayList<>();
        for (ProgressLog log : dataStore.findProgressLogs()) {
            if (log.student_id() == null || !log.student_id().trim().equalsIgnoreCase(student.student_id())) {
                continue;
            }
            Optional<LocalDate> date = DateTimes.parseDataDate(log.date());
            if (date.isEmpty()) {
                continue;
            }
            LocalDate d = date.get();
            if (from != null && d.isBefore(from)) {
                continue;
            }
            if (to != null && d.isAfter(to)) {
                continue;
            }
            entries.add(new Entry(log, d));
        }
        entries.sort(Comparator.comparing(Entry::date).thenComparing(e -> e.log().log_id()));

        List<Map<String, Object>> result = new ArrayList<>();
        for (Entry entry : entries) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("log_id", entry.log().log_id());
            view.put("student_id", student.student_id());
            view.put("date", entry.date().toString());
            view.put("text", entry.log().text());
            result.add(view);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("entries", result);
        return data;
    }

    public Map<String, Object> searchFaqs(Caller caller, Map<String, Object> args) {
        String query = Args.requireString(args, "query");
        List<Faq> matches = faqSearchService.search(query, caller.role());
        List<Map<String, Object>> results = new ArrayList<>();
        for (Faq faq : matches) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("faq_id", faq.faq_id());
            view.put("question", faq.question());
            view.put("answer", faq.answer());
            view.put("updated_at", faq.updated_at());
            results.add(view);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("results", results);
        return data;
    }

    private static Instant parseInstantQuietly(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(raw.trim()).toInstant();
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
