package com.alcovia.tools.service;

import com.alcovia.tools.error.ToolException;
import com.alcovia.tools.model.Caller;
import com.alcovia.tools.model.Coach;
import com.alcovia.tools.model.SessionRecord;
import com.alcovia.tools.model.Student;
import com.alcovia.tools.security.AuthorizationService;
import com.alcovia.tools.storage.DataStore;
import com.alcovia.tools.util.Args;
import com.alcovia.tools.util.DateTimes;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Validates action requests and encodes the safety rules for rescheduling,
 * escalation and feedback. No state is mutated here; plans are executed by
 * {@link ActionExecutor}.
 */
@Service
public class ActionGuard {

    static final int MAX_REASON_LENGTH = 100;
    static final int MIN_SUMMARY_LENGTH = 5;
    static final int MAX_SUMMARY_LENGTH = 2000;
    static final int MAX_FEEDBACK_LENGTH = 2000;
    private static final int DEFAULT_DURATION_MIN = 45;
    /** Latest FAQ policy (F017, updated 2026-09-01) supersedes F002: 12 hours' notice. */
    static final long MIN_NOTICE_HOURS = 12;
    /** Latest FAQ policy (F017): up to 3 reschedules per student per calendar month. */
    static final int MAX_RESCHEDULES_PER_MONTH = 3;
    /** FAQ F016: no sessions from 30 December to 3 January inclusive. */
    private static final int WINTER_BREAK_START_DAY = 30;
    private static final int WINTER_BREAK_END_DAY = 3;

    private final DataStore dataStore;
    private final AuthorizationService authorizationService;
    private final AuditService auditService;
    private final AppClock clock;

    public ActionGuard(DataStore dataStore,
                       AuthorizationService authorizationService,
                       AuditService auditService,
                       AppClock clock) {
        this.dataStore = dataStore;
        this.authorizationService = authorizationService;
        this.auditService = auditService;
        this.clock = clock;
    }

    public PlannedAction planReschedule(Caller caller, Map<String, Object> args) {
        String sessionId = Args.requireString(args, "session_id");
        SessionRecord session = dataStore.findSession(sessionId)
                .orElseThrow(() -> ToolException.notFound("Session not found."));
        Student student = authorizationService.requireStudentAccess(caller, session.student_id());
        OffsetDateTime newDateTime = DateTimes.parseOffsetDateTimeStrict(
                Args.requireString(args, "new_datetime"));

        String status = session.status() == null ? "" : session.status().trim().toLowerCase(Locale.ROOT);
        if ("completed".equals(status)) {
            throw ToolException.invalidRequest("Completed sessions cannot be rescheduled.");
        }
        if ("cancelled".equals(status)) {
            throw ToolException.invalidRequest("Cancelled sessions cannot be rescheduled.");
        }
        if (!"scheduled".equals(status)) {
            throw ToolException.invalidRequest("Only scheduled sessions can be rescheduled.");
        }
        if ("paused".equalsIgnoreCase(student.status())) {
            throw ToolException.invalidRequest("Sessions cannot be rescheduled while the student's programme is paused.");
        }

        OffsetDateTime now = clock.now();
        Instant nowInstant = now.toInstant();
        Instant currentStart = parseSessionStart(session);
        if (!currentStart.isAfter(nowInstant)) {
            throw ToolException.invalidRequest("Sessions that have already started or passed cannot be rescheduled.");
        }

        Instant newStart = newDateTime.toInstant();
        if (!newStart.isAfter(nowInstant)) {
            throw ToolException.invalidRequest("new_datetime must be in the future according to the application clock.");
        }

        if (newStart.equals(currentStart)) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("session_id", session.session_id());
            details.put("previous_start", currentStart.toString());
            details.put("new_start", newStart.toString());
            details.put("note", "no-op: requested datetime equals current datetime");
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("session", Views.sessionView(session));
            return new PlannedAction(response, student.student_id(), session.session_id(),
                    "noop", details, currentStart.toString(), newStart.toString(), null, null);
        }

        if (newStart.isBefore(nowInstant.plusSeconds(MIN_NOTICE_HOURS * 3600L))) {
            throw ToolException.invalidRequest(
                    "Sessions must be rescheduled at least " + MIN_NOTICE_HOURS + " hours in advance.");
        }
        java.time.LocalDate newLocalDate = newDateTime.atZoneSameInstant(clock.zone()).toLocalDate();
        boolean winterBreak = (newLocalDate.getMonthValue() == 12
                && newLocalDate.getDayOfMonth() >= WINTER_BREAK_START_DAY)
                || (newLocalDate.getMonthValue() == 1
                && newLocalDate.getDayOfMonth() <= WINTER_BREAK_END_DAY);
        if (winterBreak) {
            throw ToolException.invalidRequest(
                    "No sessions can be scheduled during the winter break (30 December to 3 January).");
        }
        if (reschedulesThisMonth(student.student_id()) >= MAX_RESCHEDULES_PER_MONTH) {
            throw ToolException.forbidden(
                    "This student has reached the monthly limit of " + MAX_RESCHEDULES_PER_MONTH + " reschedules.");
        }

        checkConflicts(session, student, newStart);

        String formattedNewStart = DateTimes.formatInZone(newDateTime, clock.zone());
        SessionRecord updated = copyWithStart(session, formattedNewStart);
        List<SessionRecord> originalSessions = dataStore.findSessions();
        List<SessionRecord> updatedSessions = new ArrayList<>(originalSessions.size());
        for (SessionRecord candidate : originalSessions) {
            updatedSessions.add(session.session_id().equals(candidate.session_id()) ? updated : candidate);
        }

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("session_id", session.session_id());
        details.put("previous_start", currentStart.toString());
        details.put("new_start", newStart.toString());
        details.put("previous_start_raw", session.start());
        details.put("new_start_raw", formattedNewStart);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("session", Views.sessionView(updated));

        return new PlannedAction(
                response, student.student_id(), session.session_id(), "success", details,
                currentStart.toString(), newStart.toString(),
                () -> dataStore.saveSessions(updatedSessions),
                () -> dataStore.saveSessions(originalSessions));
    }

    public PlannedAction planEscalation(Caller caller, Map<String, Object> args) {
        String studentId = Args.requireString(args, "student_id");
        Student student = authorizationService.requireStudentAccess(caller, studentId);
        String reason = Args.requireString(args, "reason");
        String summary = Args.requireString(args, "summary");
        if (reason.length() > MAX_REASON_LENGTH) {
            throw ToolException.invalidRequest("Argument 'reason' must be at most " + MAX_REASON_LENGTH + " characters.");
        }
        if (summary.length() < MIN_SUMMARY_LENGTH || summary.length() > MAX_SUMMARY_LENGTH) {
            throw ToolException.invalidRequest(
                    "Argument 'summary' must be between " + MIN_SUMMARY_LENGTH + " and " + MAX_SUMMARY_LENGTH + " characters.");
        }
        Coach coach = authorizationService.requireAssignedCoach(student);
        String taskId = auditService.nextTaskId();

        Map<String, Object> task = new LinkedHashMap<>();
        task.put("task_id", taskId);
        task.put("student_id", student.student_id());
        task.put("coach_id", coach.coach_id());
        task.put("reason", reason);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("task", task);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("task_id", taskId);
        details.put("coach_id", coach.coach_id());
        details.put("reason", reason);
        details.put("summary", summary);

        return new PlannedAction(response, student.student_id(), null, "success", details, null, null, null, null);
    }

    public PlannedAction planFeedback(Caller caller, Map<String, Object> args) {
        String studentId = Args.requireString(args, "student_id");
        Student student = authorizationService.requireStudentAccess(caller, studentId);
        String text = Args.requireString(args, "text");
        if (text.length() > MAX_FEEDBACK_LENGTH) {
            throw ToolException.invalidRequest(
                    "Argument 'text' must be at most " + MAX_FEEDBACK_LENGTH + " characters.");
        }
        String feedbackId = auditService.nextFeedbackId();

        Map<String, Object> feedback = new LinkedHashMap<>();
        feedback.put("feedback_id", feedbackId);
        feedback.put("student_id", student.student_id());
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("feedback", feedback);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("feedback_id", feedbackId);
        details.put("text", text);

        return new PlannedAction(response, student.student_id(), null, "success", details, null, null, null, null);
    }

    private long reschedulesThisMonth(String studentId) {
        java.time.ZoneId zone = clock.zone();
        java.time.YearMonth currentMonth = java.time.YearMonth.from(clock.now().atZoneSameInstant(zone).toLocalDate());
        return auditService.readAll().stream()
                .filter(entry -> "reschedule_session".equals(entry.type()))
                .filter(entry -> "success".equals(entry.status()))
                .filter(entry -> studentId.equals(entry.student_id()))
                .filter(entry -> {
                    if (entry.timestamp() == null) {
                        return false;
                    }
                    try {
                        return java.time.YearMonth.from(OffsetDateTime.parse(entry.timestamp())
                                .atZoneSameInstant(zone).toLocalDate()).equals(currentMonth);
                    } catch (RuntimeException ex) {
                        return false;
                    }
                })
                .count();
    }

    private void checkConflicts(SessionRecord target, Student student, Instant newStart) {
        int targetDuration = durationOf(target);
        Instant newEnd = newStart.plusSeconds(targetDuration * 60L);
        Map<String, SessionRecord> unique = new LinkedHashMap<>();
        for (SessionRecord other : dataStore.findSessions()) {
            if (other.session_id() == null || other.session_id().equals(target.session_id())) {
                continue;
            }
            String status = other.status() == null ? "" : other.status().trim().toLowerCase(Locale.ROOT);
            if ("cancelled".equals(status)) {
                continue;
            }
            unique.putIfAbsent(other.session_id(), other);
        }
        for (SessionRecord other : unique.values()) {
            Instant otherStart;
            try {
                otherStart = parseSessionStart(other);
            } catch (ToolException ex) {
                continue;
            }
            Instant otherEnd = otherStart.plusSeconds(durationOf(other) * 60L);
            boolean overlaps = newStart.isBefore(otherEnd) && otherStart.isBefore(newEnd);
            if (!overlaps) {
                continue;
            }
            boolean sameStudent = student.student_id().equals(other.student_id());
            boolean sameMentor = target.mentor_id() != null && !target.mentor_id().isBlank()
                    && target.mentor_id().equals(other.mentor_id());
            if (sameStudent) {
                throw ToolException.invalidRequest(
                        "The requested time conflicts with the student's other session " + other.session_id() + ".");
            }
            if (sameMentor) {
                throw ToolException.invalidRequest(
                        "The requested time conflicts with another session assigned to this mentor.");
            }
        }
    }

    private static int durationOf(SessionRecord session) {
        Integer duration = session.duration_min();
        return duration == null || duration <= 0 ? DEFAULT_DURATION_MIN : duration;
    }

    private static Instant parseSessionStart(SessionRecord session) {
        try {
            return OffsetDateTime.parse(session.start().trim()).toInstant();
        } catch (RuntimeException ex) {
            throw ToolException.invalidRequest("Session has an invalid start datetime.");
        }
    }

    private static SessionRecord copyWithStart(SessionRecord s, String newStart) {
        return new SessionRecord(
                s.session_id(), s.student_id(), s.mentor_id(), s.mentor_name(), s.type(),
                newStart, s.duration_min(), s.status(), s.internal_note(), s.summary_for_family());
    }
}
