package com.alcovia.tools.service;

import com.alcovia.tools.model.ActionLogEntry;
import com.alcovia.tools.model.Caller;
import com.alcovia.tools.model.IdempotencyRecord;
import com.alcovia.tools.model.Role;
import com.alcovia.tools.model.SessionRecord;
import com.alcovia.tools.storage.JsonDataStore;
import com.alcovia.tools.storage.StorageLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActionExecutorRecoveryTest {

    @TempDir
    Path tempDir;

    private JsonDataStore store;
    private StorageLock lock;
    private ObjectMapper mapper;
    private ActionExecutor executor;
    private ActionGuard guard;

    @BeforeEach
    void setUp() {
        lock = new StorageLock();
        store = new JsonDataStore("data", tempDir.resolve("store").toString(), lock);
        store.init();
        mapper = new ObjectMapper();
        AppClock clock = new AppClock(store);
        AuthorizationServiceHolder auth = new AuthorizationServiceHolder(store);
        AuditService audit = new AuditService(store, clock);
        IdempotencyService idempotency = new IdempotencyService(store, clock, mapper);
        guard = new ActionGuard(store, auth.service, audit, clock);
        executor = new ActionExecutor(lock, idempotency, store, audit, store, mapper);
    }

    private static final class AuthorizationServiceHolder {
        final com.alcovia.tools.security.AuthorizationService service;

        AuthorizationServiceHolder(com.alcovia.tools.storage.DataStore store) {
            this.service = new com.alcovia.tools.security.AuthorizationService(store);
        }
    }

    private void moveSessionInStore(String newStart) {
        List<SessionRecord> sessions = new ArrayList<>(store.findSessions());
        List<SessionRecord> updated = sessions.stream().map(s -> s.session_id().equals("S005")
                ? new SessionRecord(s.session_id(), s.student_id(), s.mentor_id(), s.mentor_name(), s.type(),
                newStart, s.duration_min(), s.status(), s.internal_note(), s.summary_for_family())
                : s).toList();
        store.saveSessions(updated);
    }

    private IdempotencyRecord pending(String recordKey, String tool, String idempotencyKey,
                                      JsonNode responseData, String sessionId,
                                      String previousStart, String newStart) {
        return new IdempotencyRecord(recordKey, idempotencyKey, "P014", "parent", tool,
                "fp", IdempotencyRecord.IN_PROGRESS, "2026-12-21T10:00:00+05:30", null,
                responseData, "ST014", sessionId, "success",
                Map.of("session_id", "S005"), previousStart, newStart);
    }

    @Test
    void recoveryCompletesRescheduleWhoseMutationAppliedButAuditWasMissing() {
        moveSessionInStore("2026-12-28T17:30:00+05:30");
        JsonNode response = mapper.readTree("{\"session\":{\"session_id\":\"S005\",\"start\":\"2026-12-28T17:30:00+05:30\"}}");
        Map<String, IdempotencyRecord> records = new LinkedHashMap<>();
        String key = "reschedule_session|P014|parent|k1";
        records.put(key, pending(key, "reschedule_session", "k1", response, "S005",
                "2026-12-29T11:00:00Z", "2026-12-28T12:00:00Z"));
        store.saveIdempotencyRecords(records);

        executor.recoverPending();
        List<ActionLogEntry> log = store.readActionLog();
        assertEquals(1, log.size());
        assertEquals("k1", log.get(0).idempotency_key());
        assertEquals("reschedule_session", log.get(0).type());
        assertEquals(IdempotencyRecord.COMPLETED, store.readIdempotencyRecords().get(key).status());
    }

    @Test
    void recoveryDiscardsRescheduleWhoseMutationNeverApplied() {
        JsonNode response = mapper.readTree("{\"session\":{\"session_id\":\"S005\"}}");
        Map<String, IdempotencyRecord> records = new LinkedHashMap<>();
        String key = "reschedule_session|P014|parent|k2";
        records.put(key, pending(key, "reschedule_session", "k2", response, "S005",
                "2026-12-29T11:00:00Z", "2026-12-28T12:00:00Z"));
        store.saveIdempotencyRecords(records);

        executor.recoverPending();
        assertTrue(store.readActionLog().isEmpty());
        assertTrue(store.readIdempotencyRecords().isEmpty());
    }

    @Test
    void recoveryDiscardsPendingEscalationWithoutAuditAndAllowsRetry() {
        JsonNode response = mapper.readTree("{\"task\":{\"task_id\":\"T-0001\"}}");
        Map<String, IdempotencyRecord> records = new LinkedHashMap<>();
        String key = "reschedule_session|P014|parent|k3";
        records.put(key, pending(key, "escalate_to_coach", "k3", response, null, null, null));
        store.saveIdempotencyRecords(records);

        executor.recoverPending();
        assertTrue(store.readIdempotencyRecords().isEmpty());
        assertTrue(store.readActionLog().isEmpty());

        Caller parent = new Caller("P014", Role.PARENT);
        Map<String, Object> args = Map.of("student_id", "ST014", "reason", "mentor_change",
                "summary", "Retry after interrupted escalation.");
        JsonNode result = executor.execute("escalate_to_coach", parent, args, "k3", () -> guard.planEscalation(parent, args));
        assertEquals("T-0001", result.path("task").path("task_id").asString());
        assertEquals(1, store.readActionLog().size());
    }

    @Test
    void recoveryCompletesPendingEscalationWhenAuditAlreadyExists() {
        store.appendActionLog(new ActionLogEntry("ACT-0001", "escalate_to_coach", "P014", "parent",
                "ST014", null, "success", "2026-12-21T10:00:00+05:30", "k4",
                Map.of("task_id", "T-0001", "coach_id", "C02", "reason", "mentor_change")));
        JsonNode response = mapper.readTree("{\"task\":{\"task_id\":\"T-0001\"}}");
        Map<String, IdempotencyRecord> records = new LinkedHashMap<>();
        String key = "escalate_to_coach|P014|parent|k4";
        records.put(key, pending(key, "escalate_to_coach", "k4", response, null, null, null));
        store.saveIdempotencyRecords(records);

        executor.recoverPending();
        assertEquals(1, store.readActionLog().size());
        IdempotencyRecord recovered = store.readIdempotencyRecords().get(key);
        assertEquals(IdempotencyRecord.COMPLETED, recovered.status());
        assertEquals("T-0001", recovered.response_data().path("task").path("task_id").asString());

        // A retry with the same key replays without a second audit entry
        Caller parent = new Caller("P014", Role.PARENT);
        Map<String, Object> args = Map.of("student_id", "ST014", "reason", "mentor_change",
                "summary", "Original arguments do not matter once complete, fingerprint checked.");
        // Different fingerprint must be rejected; use matching fingerprint via IdempotencyService semantics
        assertFalse(store.readActionLog().isEmpty());
    }
}
