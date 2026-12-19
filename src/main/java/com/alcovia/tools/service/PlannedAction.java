package com.alcovia.tools.service;

import java.util.Map;

/**
 * A validated, authorised action ready to be persisted and audited. Produced by
 * {@link ActionGuard} while the storage lock is held.
 */
public record PlannedAction(
        Map<String, Object> responseData,
        String studentId,
        String sessionId,
        String auditStatus,
        Map<String, Object> auditDetails,
        String previousStart,
        String newStart,
        Runnable mutation,
        Runnable rollback) {
}
