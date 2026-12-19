package com.alcovia.tools.service;

import com.alcovia.tools.error.ToolException;
import com.alcovia.tools.model.Caller;
import com.alcovia.tools.model.IdempotencyRecord;
import com.alcovia.tools.storage.IdempotencyStore;
import com.alcovia.tools.util.DateTimes;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Idempotency key validation, caller/tool scoping, argument normalisation and
 * request fingerprinting. Persistence is delegated to {@link IdempotencyStore}.
 */
@Service
public class IdempotencyService {

    public static final int MAX_KEY_LENGTH = 255;
    private static final String KEY_PATTERN = "[A-Za-z0-9._:~-]+";

    private final IdempotencyStore idempotencyStore;
    private final AppClock clock;
    private final ObjectMapper mapper;

    public IdempotencyService(IdempotencyStore idempotencyStore, AppClock clock, ObjectMapper mapper) {
        this.idempotencyStore = idempotencyStore;
        this.clock = clock;
        this.mapper = mapper;
    }

    public String validateKey(String rawKey) {
        if (rawKey == null) {
            return null;
        }
        if (rawKey.isEmpty() || rawKey.length() > MAX_KEY_LENGTH || !rawKey.matches(KEY_PATTERN)) {
            throw ToolException.invalidRequest(
                    "Invalid Idempotency-Key header. Use 1 to " + MAX_KEY_LENGTH
                            + " characters from A-Z, a-z, 0-9 and . _ : ~ -.");
        }
        return rawKey;
    }

    public String compositeKey(String tool, Caller caller, String idempotencyKey) {
        return tool + "|" + caller.callerId() + "|" + caller.role().value() + "|" + idempotencyKey;
    }

    public Map<String, Object> normalizeArgs(String tool, Map<String, Object> rawArgs) {
        Map<String, Object> normalized = new TreeMap<>();
        if (rawArgs != null) {
            for (Map.Entry<String, Object> entry : rawArgs.entrySet()) {
                Object value = entry.getValue();
                if (value instanceof String str) {
                    String trimmed = str.trim();
                    if ("new_datetime".equals(entry.getKey())) {
                        trimmed = canonicalInstant(trimmed);
                    }
                    normalized.put(entry.getKey(), trimmed);
                } else {
                    normalized.put(entry.getKey(), value);
                }
            }
        }
        return normalized;
    }

    public String fingerprint(String tool, Caller caller, Map<String, Object> normalizedArgs) {
        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("caller_id", caller.callerId());
        canonical.put("role", caller.role().value());
        canonical.put("tool", tool);
        canonical.put("args", normalizedArgs);
        String payload;
        try {
            payload = mapper.writeValueAsString(canonical);
        } catch (RuntimeException e) {
            throw ToolException.invalidRequest("Request arguments could not be normalised.");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    public IdempotencyRecord pendingRecord(String recordKey,
                                           String idempotencyKey,
                                           Caller caller,
                                           String tool,
                                           String fingerprint,
                                           tools.jackson.databind.JsonNode responseData,
                                           PlannedAction plan) {
        return new IdempotencyRecord(
                recordKey, idempotencyKey, caller.callerId(), caller.role().value(), tool,
                fingerprint, IdempotencyRecord.IN_PROGRESS,
                DateTimes.formatInZone(clock.now(), clock.zone()), null,
                responseData, plan.studentId(), plan.sessionId(), plan.auditStatus(), plan.auditDetails(),
                plan.previousStart(), plan.newStart());
    }

    public IdempotencyRecord complete(IdempotencyRecord record) {
        return new IdempotencyRecord(
                record.record_key(), record.idempotency_key(), record.caller_id(), record.role(),
                record.tool(), record.fingerprint(), IdempotencyRecord.COMPLETED,
                record.created_at(), DateTimes.formatInZone(clock.now(), clock.zone()),
                record.response_data(), record.student_id(), record.session_id(),
                record.audit_status(), record.audit_details(),
                record.previous_start(), record.new_start());
    }

    private String canonicalInstant(String raw) {
        try {
            return "instant:" + DateTimes.parseOffsetDateTimeStrict(raw).toInstant();
        } catch (ToolException ex) {
            return raw;
        }
    }
}
