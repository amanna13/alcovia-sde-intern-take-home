package com.alcovia.tools.storage;

import com.alcovia.tools.model.ActionLogEntry;
import com.alcovia.tools.model.Coach;
import com.alcovia.tools.model.Faq;
import com.alcovia.tools.model.IdempotencyRecord;
import com.alcovia.tools.model.Meta;
import com.alcovia.tools.model.Parent;
import com.alcovia.tools.model.ProgressLog;
import com.alcovia.tools.model.Roadmap;
import com.alcovia.tools.model.SessionRecord;
import com.alcovia.tools.model.Student;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * File-backed implementation of the data, audit and idempotency stores.
 *
 * <p>The pristine dataset in {@code alcovia.data-dir} is never modified. Runtime state
 * lives in {@code alcovia.store-dir}, seeded from the dataset on first start and fully
 * restored from it by {@link #reset()}.
 *
 * <p>Limitations: writes are atomic per file and serialised by a single-process lock,
 * but there is no cross-file transaction. Idempotency records are written before the
 * mutation and reconciled against the audit log during recovery.</p>
 */
@Component
public class JsonDataStore implements DataStore, ActionLogStore, IdempotencyStore {

    private static final Logger log = LoggerFactory.getLogger(JsonDataStore.class);

    public static final String ACTIONS_LOG = "actions_log.jsonl";
    public static final String IDEMPOTENCY_FILE = "idempotency.json";

    private static final List<String> DATASET_FILES = List.of(
            "students.json", "parents.json", "coaches.json", "roadmaps.json",
            "sessions.json", "progress_logs.json", "faqs.json", "meta.json");

    private final Path sourceDir;
    private final Path storeDir;
    private final StorageLock storageLock;
    private final ObjectMapper mapper = new ObjectMapper();

    public JsonDataStore(@Value("${alcovia.data-dir:data}") String dataDir,
                         @Value("${alcovia.store-dir:store}") String storeDir,
                         StorageLock storageLock) {
        this.sourceDir = Paths.get(dataDir).toAbsolutePath().normalize();
        this.storeDir = Paths.get(storeDir).toAbsolutePath().normalize();
        this.storageLock = storageLock;
    }

    public ObjectMapper mapper() {
        return mapper;
    }

    public Path storeDir() {
        return storeDir;
    }

    @PostConstruct
    public void init() {
        storageLock.lock();
        try {
            if (!Files.isDirectory(sourceDir)) {
                throw new IllegalStateException("Dataset directory not found: " + sourceDir);
            }
            Files.createDirectories(storeDir);
            for (String fileName : DATASET_FILES) {
                Path source = sourceDir.resolve(fileName);
                if (!Files.exists(source)) {
                    throw new IllegalStateException("Required dataset file missing: " + source);
                }
                Path target = storeDir.resolve(fileName);
                if (!Files.exists(target)) {
                    copyAtomically(source, target);
                } else {
                    recoverIfCorrupt(target);
                }
            }
            recoverIfCorrupt(storeDir.resolve(IDEMPOTENCY_FILE));
            cleanTempFiles();
        } catch (IOException e) {
            throw new IllegalStateException("Unable to initialise store: " + e.getMessage(), e);
        } finally {
            storageLock.unlock();
        }
    }

    // ------------------------------------------------------------------ dataset reads

    @Override
    public List<Student> findStudents() {
        return readDataset("students.json", new TypeReference<List<Student>>() {
        });
    }

    @Override
    public Optional<Student> findStudent(String studentId) {
        if (studentId == null) {
            return Optional.empty();
        }
        return findStudents().stream().filter(s -> studentId.equals(s.student_id())).findFirst();
    }

    @Override
    public List<Parent> findParents() {
        return readDataset("parents.json", new TypeReference<List<Parent>>() {
        });
    }

    @Override
    public Optional<Parent> findParent(String parentId) {
        if (parentId == null) {
            return Optional.empty();
        }
        return findParents().stream().filter(p -> parentId.equals(p.parent_id())).findFirst();
    }

    @Override
    public List<Coach> findCoaches() {
        return readDataset("coaches.json", new TypeReference<List<Coach>>() {
        });
    }

    @Override
    public Optional<Coach> findCoach(String coachId) {
        if (coachId == null) {
            return Optional.empty();
        }
        return findCoaches().stream().filter(c -> coachId.equals(c.coach_id())).findFirst();
    }

    @Override
    public Optional<Roadmap> findRoadmap(String studentId) {
        if (studentId == null) {
            return Optional.empty();
        }
        List<Roadmap> roadmaps = readDataset("roadmaps.json", new TypeReference<List<Roadmap>>() {
        });
        return roadmaps.stream().filter(r -> studentId.equals(r.student_id())).findFirst();
    }

    @Override
    public List<SessionRecord> findSessions() {
        return readDataset("sessions.json", new TypeReference<List<SessionRecord>>() {
        });
    }

    @Override
    public Optional<SessionRecord> findSession(String sessionId) {
        if (sessionId == null) {
            return Optional.empty();
        }
        return findSessions().stream().filter(s -> sessionId.equals(s.session_id())).findFirst();
    }

    @Override
    public void saveSessions(List<SessionRecord> sessions) {
        storageLock.lock();
        try {
            writeJsonAtomically(storeDir.resolve("sessions.json"), sessions);
        } catch (IOException e) {
            throw new IllegalStateException("Unable to persist sessions: " + e.getMessage(), e);
        } finally {
            storageLock.unlock();
        }
    }

    @Override
    public List<ProgressLog> findProgressLogs() {
        return readDataset("progress_logs.json", new TypeReference<List<ProgressLog>>() {
        });
    }

    @Override
    public List<Faq> findFaqs() {
        return readDataset("faqs.json", new TypeReference<List<Faq>>() {
        });
    }

    @Override
    public Meta loadMeta() {
        return readDataset("meta.json", new TypeReference<Meta>() {
        });
    }

    @Override
    public void reset() {
        storageLock.lock();
        try {
            Files.createDirectories(storeDir);
            for (String fileName : DATASET_FILES) {
                copyAtomically(sourceDir.resolve(fileName), storeDir.resolve(fileName));
            }
            deleteWithBackup(storeDir.resolve(ACTIONS_LOG));
            deleteWithBackup(storeDir.resolve(IDEMPOTENCY_FILE));
            cleanTempFiles();
        } catch (IOException e) {
            throw new IllegalStateException("Unable to reset store: " + e.getMessage(), e);
        } finally {
            storageLock.unlock();
        }
    }

    // ------------------------------------------------------------------ audit log

    @Override
    public List<ActionLogEntry> readActionLog() {
        storageLock.lock();
        try {
            Path path = storeDir.resolve(ACTIONS_LOG);
            if (!Files.exists(path)) {
                return List.of();
            }
            List<ActionLogEntry> entries = new ArrayList<>();
            for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                if (line.isBlank()) {
                    continue;
                }
                try {
                    entries.add(mapper.readValue(line, ActionLogEntry.class));
                } catch (RuntimeException e) {
                    log.warn("Skipping malformed action log line: {}", e.getMessage());
                }
            }
            return entries;
        } catch (IOException e) {
            throw new IllegalStateException("Unable to read action log: " + e.getMessage(), e);
        } finally {
            storageLock.unlock();
        }
    }

    @Override
    public void appendActionLog(ActionLogEntry entry) {
        storageLock.lock();
        try {
            Files.createDirectories(storeDir);
            String line = mapper.writeValueAsString(entry) + System.lineSeparator();
            Path path = storeDir.resolve(ACTIONS_LOG);
            try (FileChannel channel = FileChannel.open(path,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
                ByteBuffer buffer = ByteBuffer.wrap(line.getBytes(StandardCharsets.UTF_8));
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                channel.force(true);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Unable to append action log: " + e.getMessage(), e);
        } finally {
            storageLock.unlock();
        }
    }

    // ------------------------------------------------------------------ idempotency

    @Override
    public Map<String, IdempotencyRecord> readIdempotencyRecords() {
        storageLock.lock();
        try {
            Path path = storeDir.resolve(IDEMPOTENCY_FILE);
            if (!Files.exists(path)) {
                return new LinkedHashMap<>();
            }
            Map<String, IdempotencyRecord> records = readJsonOrBackup(path,
                    new TypeReference<LinkedHashMap<String, IdempotencyRecord>>() {
                    });
            return records == null ? new LinkedHashMap<>() : new LinkedHashMap<>(records);
        } finally {
            storageLock.unlock();
        }
    }

    @Override
    public void saveIdempotencyRecords(Map<String, IdempotencyRecord> records) {
        storageLock.lock();
        try {
            Files.createDirectories(storeDir);
            writeJsonAtomically(storeDir.resolve(IDEMPOTENCY_FILE), records);
        } catch (IOException e) {
            throw new IllegalStateException("Unable to persist idempotency records: " + e.getMessage(), e);
        } finally {
            storageLock.unlock();
        }
    }

    // ------------------------------------------------------------------ helpers

    private <T> T readDataset(String fileName, TypeReference<T> type) {
        storageLock.lock();
        try {
            return readJsonOrBackup(storeDir.resolve(fileName), type);
        } finally {
            storageLock.unlock();
        }
    }

    private <T> T readJsonOrBackup(Path path, TypeReference<T> type) {
        if (!Files.exists(path)) {
            Path backup = backupPath(path);
            if (Files.exists(backup)) {
                try {
                    T value = mapper.readValue(Files.readAllBytes(backup), type);
                    restoreFromBackup(path, backup);
                    return value;
                } catch (IOException e) {
                    throw new IllegalStateException("Unable to read " + path.getFileName(), e);
                }
            }
            throw new IllegalStateException("Store file missing: " + path.getFileName());
        }
        try {
            return mapper.readValue(Files.readAllBytes(path), type);
        } catch (RuntimeException | IOException firstFailure) {
            Path backup = backupPath(path);
            if (Files.exists(backup)) {
                try {
                    T value = mapper.readValue(Files.readAllBytes(backup), type);
                    log.warn("Recovered {} from backup after read failure", path.getFileName());
                    restoreFromBackup(path, backup);
                    return value;
                } catch (IOException | RuntimeException ignored) {
                    // fall through to original failure
                }
            }
            throw new IllegalStateException("Unable to read store file " + path.getFileName(), firstFailure);
        }
    }

    private void restoreFromBackup(Path path, Path backup) {
        try {
            copyAtomically(backup, path);
        } catch (IOException e) {
            log.warn("Could not restore {} from backup: {}", path.getFileName(), e.getMessage());
        }
    }

    private void recoverIfCorrupt(Path path) {
        if (!Files.exists(path)) {
            return;
        }
        try {
            mapper.readTree(Files.readAllBytes(path));
        } catch (RuntimeException | IOException e) {
            Path backup = backupPath(path);
            if (Files.exists(backup)) {
                try {
                    mapper.readTree(Files.readAllBytes(backup));
                    log.warn("Recovering corrupt {} from backup", path.getFileName());
                    copyAtomically(backup, path);
                } catch (IOException | RuntimeException backupFailure) {
                    log.warn("Backup for {} is also unreadable; reset will restore the dataset", path.getFileName());
                }
            }
        }
    }

    private void writeJsonAtomically(Path target, Object value) throws IOException {
        byte[] bytes = mapper.writeValueAsBytes(value);
        writeBytesAtomically(target, bytes);
    }

    private void copyAtomically(Path source, Path target) throws IOException {
        writeBytesAtomically(target, Files.readAllBytes(source));
    }

    private void writeBytesAtomically(Path target, byte[] bytes) throws IOException {
        Path parent = target.getParent();
        Files.createDirectories(parent);
        Path temp = parent.resolve(target.getFileName() + ".tmp-" + UUID.randomUUID());
        try {
            try (FileChannel channel = FileChannel.open(temp,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                channel.force(true);
            }
            if (Files.exists(target)) {
                Files.copy(target, backupPath(target), StandardCopyOption.REPLACE_EXISTING);
            }
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private void deleteWithBackup(Path path) throws IOException {
        Files.deleteIfExists(path);
        Files.deleteIfExists(backupPath(path));
    }

    private void cleanTempFiles() throws IOException {
        if (!Files.isDirectory(storeDir)) {
            return;
        }
        try (Stream<Path> stream = Files.list(storeDir)) {
            for (Path path : stream.filter(p -> p.getFileName().toString().contains(".tmp-")).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static Path backupPath(Path path) {
        return path.resolveSibling(path.getFileName() + ".bak");
    }
}
