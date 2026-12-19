package com.alcovia.tools.service;

import com.alcovia.tools.model.ActionLogEntry;
import com.alcovia.tools.storage.ActionLogStore;
import com.alcovia.tools.util.DateTimes;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * Append-only audit trail for successful action tool calls. Callers must hold the
 * shared storage lock while calling write methods.
 */
@Service
public class AuditService {

    private final ActionLogStore actionLogStore;
    private final AppClock clock;

    public AuditService(ActionLogStore actionLogStore, AppClock clock) {
        this.actionLogStore = actionLogStore;
        this.clock = clock;
    }

    public String nextTaskId() {
        return String.format("T-%04d", countByType("escalate_to_coach") + 1);
    }

    public String nextFeedbackId() {
        return String.format("FB-%04d", countByType("log_feedback") + 1);
    }

    public ActionLogEntry append(String type,
                                 String callerId,
                                 String role,
                                 String studentId,
                                 String sessionId,
                                 String status,
                                 String idempotencyKey,
                                 Map<String, Object> details) {
        List<ActionLogEntry> existing = actionLogStore.readActionLog();
        String actionId = String.format("ACT-%04d", existing.size() + 1);
        String timestamp = DateTimes.formatInZone(clock.now(), clock.zone());
        ActionLogEntry entry = new ActionLogEntry(
                actionId, type, callerId, role, studentId, sessionId,
                status, timestamp, idempotencyKey, details);
        actionLogStore.appendActionLog(entry);
        return entry;
    }

    public List<ActionLogEntry> readAll() {
        return actionLogStore.readActionLog();
    }

    private long countByType(String type) {
        return actionLogStore.readActionLog().stream()
                .filter(entry -> type.equals(entry.type()))
                .count();
    }
}
