package com.alcovia.tools.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;

import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record IdempotencyRecord(
        String record_key,
        String idempotency_key,
        String caller_id,
        String role,
        String tool,
        String fingerprint,
        String status,
        String created_at,
        String completed_at,
        JsonNode response_data,
        String student_id,
        String session_id,
        String audit_status,
        Map<String, Object> audit_details,
        String previous_start,
        String new_start) {

    public static final String IN_PROGRESS = "in_progress";
    public static final String COMPLETED = "completed";
}
