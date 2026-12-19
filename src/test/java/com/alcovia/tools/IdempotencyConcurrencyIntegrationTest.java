package com.alcovia.tools;

import com.alcovia.tools.model.Caller;
import com.alcovia.tools.security.AuthorizationService;
import com.alcovia.tools.service.ActionExecutor;
import com.alcovia.tools.service.ActionGuard;
import com.alcovia.tools.service.AppClock;
import com.alcovia.tools.service.AuditService;
import com.alcovia.tools.service.FaqSearchService;
import com.alcovia.tools.service.IdempotencyService;
import com.alcovia.tools.service.ReadToolsService;
import com.alcovia.tools.service.ToolDispatcher;
import com.alcovia.tools.storage.JsonDataStore;
import com.alcovia.tools.storage.StorageLock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdempotencyConcurrencyIntegrationTest extends IntegrationTestSupport {

    @Autowired
    private ToolDispatcher dispatcher;

    private Path actionsLog() {
        return Path.of("target/test-store/actions_log.jsonl");
    }

    private List<String> actionLines() throws Exception {
        if (!Files.exists(actionsLog())) {
            return List.of();
        }
        return Files.readAllLines(actionsLog()).stream().filter(l -> !l.isBlank()).toList();
    }

    @Test
    void escalationReplayWithSameKeyReturnsSameTaskWithoutSecondAudit() throws Exception {
        Map<String, Object> escalateArgs = args(
                "student_id", "ST009", "reason", "mentor_change", "summary", "Parent wants a different mentor slot.");
        JsonNode first = data(invoke("escalate_to_coach", "P009", "parent", escalateArgs, "esc-key-1"));
        JsonNode second = data(invoke("escalate_to_coach", "P009", "parent", escalateArgs, "esc-key-1"));
        assertEquals(first, second);
        assertEquals("T-0001", second.path("task").path("task_id").asString());
        assertEquals(1, actionLines().size());
    }

    @Test
    void rescheduleReplayReturnsStoredResponseAcrossEquivalentDatetimeFormats() throws Exception {
        JsonNode first = data(invoke("reschedule_session", "P014", "parent",
                args("session_id", "S005", "new_datetime", "2026-12-28T17:30:00+05:30"), "res-key-1"));
        JsonNode replay = data(invoke("reschedule_session", "P014", "parent",
                args("session_id", "S005", "new_datetime", "2026-12-28T12:00:00Z"), "res-key-1"));
        assertEquals(first, replay);
        assertEquals("2026-12-28T17:30:00+05:30", replay.path("session").path("start").asString());
        assertEquals(1, actionLines().size());
    }

    @Test
    void sameKeyWithDifferentArgumentsIsRejected() throws Exception {
        data(invoke("escalate_to_coach", "P009", "parent",
                args("student_id", "ST009", "reason", "mentor_change", "summary", "First valid summary text."), "esc-key-2"));
        JsonNode conflict = invoke("escalate_to_coach", "P009", "parent",
                args("student_id", "ST009", "reason", "mentor_change", "summary", "Different summary text."), "esc-key-2");
        assertError(conflict, "invalid_request");
        assertEquals(1, actionLines().size());
    }

    @Test
    void sameKeyDifferentToolIsScopedSeparately() throws Exception {
        JsonNode escalate = data(invoke("escalate_to_coach", "P009", "parent",
                args("student_id", "ST009", "reason", "mentor_change", "summary", "First valid summary text."), "shared-key"));
        JsonNode feedback = data(invoke("log_feedback", "P009", "parent",
                args("student_id", "ST009", "text", "Some feedback text"), "shared-key"));
        assertEquals("T-0001", escalate.path("task").path("task_id").asString());
        assertEquals("FB-0001", feedback.path("feedback").path("feedback_id").asString());
        assertEquals(2, actionLines().size());
    }

    @Test
    void sameKeyDifferentCallerIsScopedSeparately() throws Exception {
        JsonNode p014 = data(invoke("reschedule_session", "P014", "parent",
                args("session_id", "S005", "new_datetime", "2026-12-28T17:30:00+05:30"), "shared-key"));
        JsonNode p001 = data(invoke("reschedule_session", "P001", "parent",
                args("session_id", "S001", "new_datetime", "2027-02-01T17:30:00+05:30"), "shared-key"));
        assertEquals("S005", p014.path("session").path("session_id").asString());
        assertEquals("S001", p001.path("session").path("session_id").asString());
        assertEquals(2, actionLines().size());
    }

    @Test
    void invalidIdempotencyKeysAreRejected() throws Exception {
        assertError(invoke("log_feedback", "ST010", "teen",
                args("student_id", "ST010", "text", "Valid feedback text"), "has space"), "invalid_request");
        assertError(invoke("log_feedback", "ST010", "teen",
                args("student_id", "ST010", "text", "Valid feedback text"), "k".repeat(256)), "invalid_request");
        assertError(invoke("log_feedback", "ST010", "teen",
                args("student_id", "ST010", "text", "Valid feedback text"), ""), "invalid_request");
        assertEquals(0, actionLines().size());
    }

    @Test
    void failedActionDoesNotConsumeIdempotencyKey() throws Exception {
        assertError(invoke("log_feedback", "P001", "parent",
                args("student_id", "ST002", "text", "Unauthorized feedback text"), "retry-key"), "forbidden");
        JsonNode success = data(invoke("log_feedback", "P001", "parent",
                args("student_id", "ST001", "text", "Authorised feedback text"), "retry-key"));
        assertEquals("FB-0001", success.path("feedback").path("feedback_id").asString());
        assertEquals(1, actionLines().size());
    }

    @Test
    void concurrentDuplicateRequestsWithSameKeyExecuteOnce() throws Exception {
        Caller caller = new Caller("P009", com.alcovia.tools.model.Role.PARENT);
        Map<String, Object> args = args("student_id", "ST009", "reason", "mentor_change",
                "summary", "Concurrent escalation should run once.");
        int threads = 12;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<JsonNode>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return (JsonNode) dispatcher.execute("escalate_to_coach", caller.callerId(), caller.role().value(), args, "concurrent-key");
            }));
        }
        start.countDown();
        Set<String> taskIds = new HashSet<>();
        for (Future<JsonNode> future : futures) {
            JsonNode response = future.get(20, TimeUnit.SECONDS);
            taskIds.add(response.path("task").path("task_id").asString());
        }
        pool.shutdown();
        assertEquals(Set.of("T-0001"), taskIds);
        assertEquals(1, actionLines().size());
    }

    @Test
    void concurrentDistinctFeedbackCallsAllPersistWithoutCorruption() throws Exception {
        Caller caller = new Caller("ST010", com.alcovia.tools.model.Role.TEEN);
        int threads = 16;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<JsonNode>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            String text = "Concurrent feedback number " + i;
            futures.add(pool.submit((Callable<JsonNode>) () -> {
                start.await();
                return (JsonNode) dispatcher.execute("log_feedback", caller.callerId(), caller.role().value(),
                        args("student_id", "ST010", "text", text), null);
            }));
        }
        start.countDown();
        Set<String> ids = new HashSet<>();
        for (Future<JsonNode> future : futures) {
            JsonNode response = future.get(20, TimeUnit.SECONDS);
            assertTrue(response.path("feedback").path("feedback_id").asString().startsWith("FB-"));
            ids.add(response.path("feedback").path("feedback_id").asString());
        }
        pool.shutdown();
        assertEquals(threads, ids.size());
        List<String> lines = actionLines();
        assertEquals(threads, lines.size());
        Set<String> auditIds = new HashSet<>();
        for (String line : lines) {
            JsonNode entry = mapper.readTree(line);
            auditIds.add(entry.path("action_id").asString());
        }
        assertEquals(threads, auditIds.size());
        // Store file remains valid JSON after concurrent writes
        assertTrue(mapper.readTree(Files.readString(Path.of("target/test-store/sessions.json"))).isArray());
    }

    @Test
    void concurrentReschedulesOfSameSessionLeaveConsistentState() throws Exception {
        Caller caller = new Caller("P014", com.alcovia.tools.model.Role.PARENT);
        String[] targets = {"2026-12-27T17:30:00+05:30", "2026-12-28T17:30:00+05:30"};
        CountDownLatch gate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Future<JsonNode>> futures = new ArrayList<>();
        for (int i = 0; i < targets.length; i++) {
            String target = targets[i];
            String key = "race-key-" + i;
            futures.add(pool.submit(() -> {
                gate.await();
                return (JsonNode) dispatcher.execute("reschedule_session", caller.callerId(), caller.role().value(),
                        args("session_id", "S005", "new_datetime", target), key);
            }));
        }
        gate.countDown();
        for (Future<JsonNode> future : futures) {
            assertEquals("S005", future.get(20, TimeUnit.SECONDS).path("session").path("session_id").asString());
        }
        pool.shutdown();
        JsonNode sessions = mapper.readTree(Files.readString(Path.of("target/test-store/sessions.json")));
        assertTrue(sessions.isArray());
        assertEquals(2, actionLines().size());
        // Final state is one of the two requested targets, applied to all S005 records
        JsonNode listing = data(invoke("list_sessions", "P014", "parent", args("student_id", "ST014")));
        String start = null;
        for (JsonNode session : listing.path("sessions")) {
            if ("S005".equals(session.path("session_id").asString())) {
                start = session.path("start").asString();
            }
        }
        assertTrue(start.equals(targets[0]) || start.equals(targets[1]));
    }

    @Test
    void successfulActionSurvivesRestartAndIdempotencyReplayWorks() throws Exception {
        JsonNode first = data(invoke("reschedule_session", "P014", "parent",
                args("session_id", "S005", "new_datetime", "2026-12-28T17:30:00+05:30"), "restart-key"));
        data(invoke("log_feedback", "ST010", "teen", args("student_id", "ST010", "text", "Before restart"), null));

        // Simulate a fresh application process pointing at the same store directory.
        StorageLock lock = new StorageLock();
        JsonDataStore store = new JsonDataStore("data", "target/test-store", lock);
        store.init();
        AppClock clock = new AppClock(store);
        AuthorizationService auth = new AuthorizationService(store);
        AuditService audit = new AuditService(store, clock);
        IdempotencyService idempotency = new IdempotencyService(store, clock, new ObjectMapper());
        ActionGuard guard = new ActionGuard(store, auth, audit, clock);
        ActionExecutor executor = new ActionExecutor(lock, idempotency, store, audit, store, new ObjectMapper());
        executor.recoverPending();
        ReadToolsService reads = new ReadToolsService(store, auth, new FaqSearchService(store, clock), clock);

        Caller parent = auth.authenticate("P014", "parent");
        Map<String, Object> rescheduleArgs = args("session_id", "S005", "new_datetime", "2026-12-28T17:30:00+05:30");
        JsonNode replay = executor.execute("reschedule_session", parent, rescheduleArgs, "restart-key",
                () -> guard.planReschedule(parent, rescheduleArgs));
        assertEquals("2026-12-28T17:30:00+05:30", replay.path("session").path("start").asString());
        assertEquals(first.path("session"), replay.path("session"));

        JsonNode sessions = mapper.valueToTree(reads.listSessions(parent, args("student_id", "ST014")));
        String s005Start = null;
        for (JsonNode session : sessions.path("sessions")) {
            if ("S005".equals(session.path("session_id").asString())) {
                s005Start = session.path("start").asString();
            }
        }
        assertEquals("2026-12-28T17:30:00+05:30", s005Start);

        Caller teen = auth.authenticate("ST010", "teen");
        JsonNode nextFeedback = executor.execute("log_feedback", teen, args("student_id", "ST010", "text", "After restart"),
                null, () -> guard.planFeedback(teen, args("student_id", "ST010", "text", "After restart")));
        assertEquals("FB-0002", nextFeedback.path("feedback").path("feedback_id").asString());
        assertEquals(3, actionLines().size());
        assertFalse(Files.readString(actionsLog()).isBlank());
    }
}
