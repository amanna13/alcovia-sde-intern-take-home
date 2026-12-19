package com.alcovia.tools.storage;

import com.alcovia.tools.model.ActionLogEntry;
import com.alcovia.tools.model.IdempotencyRecord;
import com.alcovia.tools.model.SessionRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonDataStoreTest {

    @TempDir
    Path tempDir;

    private Path storeDir;
    private StorageLock lock;
    private JsonDataStore store;

    @BeforeEach
    void setUp() {
        storeDir = tempDir.resolve("store");
        lock = new StorageLock();
        store = new JsonDataStore("data", storeDir.toString(), lock);
        store.init();
    }

    @Test
    void initSeedsRuntimeStoreFromPristineData() {
        assertTrue(Files.exists(storeDir.resolve("students.json")));
        assertTrue(Files.exists(storeDir.resolve("sessions.json")));
        assertEquals(15, store.findStudents().size());
        assertTrue(store.findStudent("ST001").isPresent());
    }

    @Test
    void saveSessionsPersistsAndResetRestoresOriginal() {
        List<SessionRecord> sessions = new ArrayList<>(store.findSessions());
        SessionRecord original = store.findSession("S005").orElseThrow();
        List<SessionRecord> modified = sessions.stream()
                .map(s -> s.session_id().equals("S005")
                        ? new SessionRecord(s.session_id(), s.student_id(), s.mentor_id(), s.mentor_name(), s.type(),
                        "2026-12-28T17:30:00+05:30", s.duration_min(), s.status(), s.internal_note(), s.summary_for_family())
                        : s)
                .toList();
        store.saveSessions(modified);

        JsonDataStore reloaded = new JsonDataStore("data", storeDir.toString(), new StorageLock());
        reloaded.init();
        assertEquals("2026-12-28T17:30:00+05:30", reloaded.findSession("S005").orElseThrow().start());

        reloaded.reset();
        assertEquals(original.start(), reloaded.findSession("S005").orElseThrow().start());
    }

    @Test
    void corruptMainFileIsRecoveredFromBackup() {
        List<SessionRecord> first = store.findSessions();
        store.saveSessions(first);
        List<SessionRecord> second = first.subList(1, first.size());
        store.saveSessions(second);
        List<SessionRecord> third = second.subList(1, second.size());
        store.saveSessions(third);

        try {
            Files.writeString(storeDir.resolve("sessions.json"), "{corrupt");
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
        List<SessionRecord> recovered = store.findSessions();
        assertEquals(second.size(), recovered.size());
        assertNotNull(recovered);
    }

    @Test
    void actionLogAppendsAndReadsSkippingMalformedLines() throws Exception {
        store.appendActionLog(new ActionLogEntry("ACT-0001", "log_feedback", "ST010", "teen",
                "ST010", null, "success", "2026-12-21T10:00:00+05:30", null, Map.of("text", "hi")));
        store.appendActionLog(new ActionLogEntry("ACT-0002", "escalate_to_coach", "P009", "parent",
                "ST009", null, "success", "2026-12-21T10:00:00+05:30", null, Map.of("reason", "mentor_change")));
        Files.writeString(storeDir.resolve(JsonDataStore.ACTIONS_LOG), "this-is-not-json\n", java.nio.file.StandardOpenOption.APPEND);
        List<ActionLogEntry> entries = store.readActionLog();
        assertEquals(2, entries.size());
        assertEquals("ACT-0001", entries.get(0).action_id());
    }

    @Test
    void idempotencyRecordsRoundTripAndResetClearsEverything() {
        Map<String, IdempotencyRecord> stored = new LinkedHashMap<>();
        stored.put("k", new IdempotencyRecord("k", "key-1", "P009", "parent", "escalate_to_coach",
                "fingerprint", IdempotencyRecord.COMPLETED, "2026-12-21T10:00:00+05:30",
                "2026-12-21T10:00:00+05:30", store.mapper().readTree("{\"task\":{\"task_id\":\"T-0001\"}}"),
                "ST009", null, "success", Map.of("task_id", "T-0001"), null, null));
        store.saveIdempotencyRecords(stored);
        Map<String, IdempotencyRecord> read = store.readIdempotencyRecords();
        assertEquals("T-0001", read.get("k").response_data().path("task").path("task_id").asString());
        assertEquals(IdempotencyRecord.COMPLETED, read.get("k").status());

        store.appendActionLog(new ActionLogEntry("ACT-0001", "log_feedback", "ST010", "teen",
                "ST010", null, "success", "2026-12-21T10:00:00+05:30", null, null));
        store.reset();
        assertFalse(Files.exists(storeDir.resolve(JsonDataStore.ACTIONS_LOG)));
        assertFalse(Files.exists(storeDir.resolve(JsonDataStore.IDEMPOTENCY_FILE)));
        assertTrue(store.readIdempotencyRecords().isEmpty());
        assertTrue(store.readActionLog().isEmpty());
    }

    @Test
    void concurrentActionLogAppendsDoNotCorruptFile() throws Exception {
        int threads = 16;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            int index = i;
            futures.add(pool.submit(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                store.appendActionLog(new ActionLogEntry("ACT-" + index, "log_feedback", "ST010", "teen",
                        "ST010", null, "success", "2026-12-21T10:00:00+05:30", null, Map.of("i", index)));
                return null;
            }));
        }
        start.countDown();
        for (Future<?> future : futures) {
            future.get(20, TimeUnit.SECONDS);
        }
        pool.shutdown();
        assertEquals(threads, store.readActionLog().size());
        assertEquals(threads, Files.readAllLines(storeDir.resolve(JsonDataStore.ACTIONS_LOG)).size());
    }

    @Test
    void initRestoresMissingRuntimeFilesFromPristineData() throws Exception {
        Files.delete(storeDir.resolve("meta.json"));
        JsonDataStore reloaded = new JsonDataStore("data", storeDir.toString(), new StorageLock());
        reloaded.init();
        assertEquals("Asia/Kolkata", reloaded.loadMeta().timezone());
    }
}
