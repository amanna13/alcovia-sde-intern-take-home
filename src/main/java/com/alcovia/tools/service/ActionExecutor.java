package com.alcovia.tools.service;

import com.alcovia.tools.error.ToolException;
import com.alcovia.tools.model.ActionLogEntry;
import com.alcovia.tools.model.Caller;
import com.alcovia.tools.model.IdempotencyRecord;
import com.alcovia.tools.model.SessionRecord;
import com.alcovia.tools.storage.DataStore;
import com.alcovia.tools.storage.IdempotencyStore;
import com.alcovia.tools.storage.StorageLock;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Central execution pipeline for all state-changing tools.
 *
 * <p>Order of operations while holding the single storage lock:
 * idempotency lookup → validation/authorisation ({@link ActionGuard}) → persist pending
 * idempotency record → mutate state → append audit record → mark idempotency completed.</p>
 *
 * <p>If the process stops mid-action, {@link #recoverPending()} reconciles pending
 * idempotency records with the audit log and persisted session state on the next start.</p>
 */
@Service
public class ActionExecutor {

    private static final Logger log = LoggerFactory.getLogger(ActionExecutor.class);

    private final StorageLock storageLock;
    private final IdempotencyService idempotencyService;
    private final IdempotencyStore idempotencyStore;
    private final AuditService auditService;
    private final DataStore dataStore;
    private final ObjectMapper mapper;

    public ActionExecutor(StorageLock storageLock,
                          IdempotencyService idempotencyService,
                          IdempotencyStore idempotencyStore,
                          AuditService auditService,
                          DataStore dataStore,
                          ObjectMapper mapper) {
        this.storageLock = storageLock;
        this.idempotencyService = idempotencyService;
        this.idempotencyStore = idempotencyStore;
        this.auditService = auditService;
        this.dataStore = dataStore;
        this.mapper = mapper;
    }

    @PostConstruct
    public void recoverPending() {
        storageLock.lock();
        try {
            Map<String, IdempotencyRecord> records = idempotencyStore.readIdempotencyRecords();
            boolean changed = false;
            for (IdempotencyRecord record : new ArrayList<>(records.values())) {
                if (!IdempotencyRecord.COMPLETED.equals(record.status())) {
                    IdempotencyRecord recovered = reconcile(record, records);
                    if (recovered != null && IdempotencyRecord.COMPLETED.equals(recovered.status())) {
                        log.info("Recovered pending idempotent action {} for tool {}", record.idempotency_key(), record.tool());
                    }
                    changed = true;
                }
            }
            if (changed) {
                idempotencyStore.saveIdempotencyRecords(records);
            }
        } finally {
            storageLock.unlock();
        }
    }

    public JsonNode execute(String tool,
                            Caller caller,
                            Map<String, Object> rawArgs,
                            String rawIdempotencyKey,
                            Supplier<PlannedAction> planner) {
        String key = idempotencyService.validateKey(rawIdempotencyKey);
        storageLock.lock();
        try {
            Map<String, IdempotencyRecord> records = null;
            String compositeKey = null;
            String fingerprint = null;
            if (key != null) {
                compositeKey = idempotencyService.compositeKey(tool, caller, key);
                Map<String, Object> normalized = idempotencyService.normalizeArgs(tool, rawArgs);
                fingerprint = idempotencyService.fingerprint(tool, caller, normalized);
                records = idempotencyStore.readIdempotencyRecords();
                IdempotencyRecord existing = records.get(compositeKey);
                if (existing != null) {
                    if (!IdempotencyRecord.COMPLETED.equals(existing.status())) {
                        existing = reconcile(existing, records);
                        idempotencyStore.saveIdempotencyRecords(records);
                    }
                    if (existing != null && IdempotencyRecord.COMPLETED.equals(existing.status())) {
                        if (!existing.fingerprint().equals(fingerprint)) {
                            throw ToolException.invalidRequest(
                                    "Idempotency-Key has already been used with different arguments.");
                        }
                        return existing.response_data();
                    }
                    records = idempotencyStore.readIdempotencyRecords();
                }
            }

            PlannedAction plan = planner.get();
            JsonNode responseData = mapper.valueToTree(plan.responseData());

            if (key != null) {
                IdempotencyRecord pending = idempotencyService.pendingRecord(
                        compositeKey, key, caller, tool, fingerprint, responseData, plan);
                records.put(compositeKey, pending);
                idempotencyStore.saveIdempotencyRecords(records);
            }

            if (plan.mutation() != null) {
                try {
                    plan.mutation().run();
                } catch (RuntimeException e) {
                    if (key != null) {
                        records.remove(compositeKey);
                        idempotencyStore.saveIdempotencyRecords(records);
                    }
                    throw storageFailure(e);
                }
            }

            try {
                auditService.append(tool, caller.callerId(), caller.role().value(),
                        plan.studentId(), plan.sessionId(), plan.auditStatus(), key, plan.auditDetails());
            } catch (RuntimeException e) {
                if (key == null) {
                    if (plan.rollback() != null) {
                        try {
                            plan.rollback().run();
                        } catch (RuntimeException rollbackFailure) {
                            log.error("Rollback failed after audit failure: {}", rollbackFailure.getMessage());
                        }
                    }
                    throw storageFailure(e);
                }
                // Pending record stays in place; recovery will complete it if the mutation applied.
                throw storageFailure(e);
            }

            if (key != null) {
                IdempotencyRecord completed = idempotencyService.complete(records.get(compositeKey));
                records.put(compositeKey, completed);
                idempotencyStore.saveIdempotencyRecords(records);
            }
            return responseData;
        } finally {
            storageLock.unlock();
        }
    }

    private IdempotencyRecord reconcile(IdempotencyRecord record, Map<String, IdempotencyRecord> records) {
        if (IdempotencyRecord.COMPLETED.equals(record.status())) {
            return record;
        }
        boolean auditExists = auditService.readAll().stream().anyMatch(entry ->
                entry.idempotency_key() != null
                        && entry.idempotency_key().equals(record.idempotency_key())
                        && record.tool().equals(entry.type())
                        && record.caller_id().equals(entry.caller_id()));
        if (auditExists) {
            IdempotencyRecord completed = idempotencyService.complete(record);
            records.put(record.record_key(), completed);
            return completed;
        }
        boolean mutationApplied = false;
        if ("reschedule_session".equals(record.tool())) {
            if (record.previous_start() != null && record.previous_start().equals(record.new_start())) {
                mutationApplied = true;
            } else if (record.session_id() != null && record.new_start() != null) {
                SessionRecord session = dataStore.findSession(record.session_id()).orElse(null);
                if (session != null && session.start() != null) {
                    try {
                        mutationApplied = OffsetDateTime.parse(session.start().trim())
                                .toInstant().toString().equals(record.new_start());
                    } catch (RuntimeException ignored) {
                        mutationApplied = false;
                    }
                }
            }
        }
        if (mutationApplied) {
            ActionLogEntry appended = auditService.append(record.tool(), record.caller_id(), record.role(),
                    record.student_id(), record.session_id(), record.audit_status(),
                    record.idempotency_key(), record.audit_details());
            log.info("Reconciled interrupted action with audit entry {}", appended.action_id());
            IdempotencyRecord completed = idempotencyService.complete(record);
            records.put(record.record_key(), completed);
            return completed;
        }
        records.remove(record.record_key());
        return null;
    }

    private static ToolException storageFailure(RuntimeException e) {
        log.error("Storage failure while executing action", e);
        if (e instanceof ToolException toolException) {
            return toolException;
        }
        return ToolException.invalidRequest("The request could not be completed. Please retry.");
    }
}
