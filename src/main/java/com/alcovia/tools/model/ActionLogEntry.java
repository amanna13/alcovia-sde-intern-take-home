package com.alcovia.tools.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ActionLogEntry(
        String action_id,
        String type,
        String caller_id,
        String role,
        String student_id,
        String session_id,
        String status,
        String timestamp,
        String idempotency_key,
        Map<String, Object> details) {
}
