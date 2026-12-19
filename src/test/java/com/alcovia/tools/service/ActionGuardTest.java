package com.alcovia.tools.service;

import com.alcovia.tools.error.ToolErrorCode;
import com.alcovia.tools.error.ToolException;
import com.alcovia.tools.model.Caller;
import com.alcovia.tools.model.Meta;
import com.alcovia.tools.model.Role;
import com.alcovia.tools.model.SessionRecord;
import com.alcovia.tools.model.Student;
import com.alcovia.tools.security.AuthorizationService;
import com.alcovia.tools.storage.DataStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ActionGuardTest {

    private DataStore store;
    private AuthorizationService auth;
    private ActionGuard guard;
    private final Caller caller = new Caller("P013", Role.PARENT);

    @BeforeEach
    void setUp() {
        store = mock(DataStore.class);
        when(store.loadMeta()).thenReturn(new Meta("2026-12-21T10:00:00+05:30", "Asia/Kolkata", ""));
        when(store.findSessions()).thenReturn(List.of(
                new SessionRecord("S100", "ST013", "M01", "Mentor", "mentor_1on1",
                        "2027-01-10T17:30:00+05:30", 45, "scheduled", null, null)));
        when(store.findSession("S100")).thenReturn(Optional.of(
                new SessionRecord("S100", "ST013", "M01", "Mentor", "mentor_1on1",
                        "2027-01-10T17:30:00+05:30", 45, "scheduled", null, null)));
        auth = mock(AuthorizationService.class);
        ActionLogStoreHolder auditStore = new ActionLogStoreHolder();
        AuditService audit = new AuditService(auditStore.store, new AppClock(store));
        guard = new ActionGuard(store, auth, audit, new AppClock(store));
    }

    private static final class ActionLogStoreHolder {
        final com.alcovia.tools.storage.ActionLogStore store = mock(com.alcovia.tools.storage.ActionLogStore.class);

        ActionLogStoreHolder() {
            when(store.readActionLog()).thenReturn(List.of());
        }
    }

    @Test
    void pausedStudentSessionCannotBeRescheduled() {
        when(auth.requireStudentAccess(any(), anyString())).thenReturn(
                new Student("ST013", "Arjun", 10, "C03", List.of("P013"), "paused", "2026-02-01", null));
        ToolException ex = assertThrows(ToolException.class, () -> guard.planReschedule(caller,
                Map.of("session_id", "S100", "new_datetime", "2027-02-01T17:30:00+05:30")));
        assertEquals(ToolErrorCode.INVALID_REQUEST, ex.getCode());
        assertTrue(ex.getMessage().contains("paused"));
    }

    @Test
    void sameDatetimeProducesNoOpPlan() {
        when(auth.requireStudentAccess(any(), anyString())).thenReturn(
                new Student("ST013", "Arjun", 10, "C03", List.of("P013"), "active", "2026-02-01", null));
        PlannedAction plan = guard.planReschedule(caller,
                Map.of("session_id", "S100", "new_datetime", "2027-01-10T17:30:00+05:30"));
        assertEquals("noop", plan.auditStatus());
        assertEquals(null, plan.mutation());
        assertEquals("2027-01-10T12:00:00Z", plan.newStart());
    }

    @Test
    void authorizationIsCheckedBeforeDatetimeValidation() {
        when(auth.requireStudentAccess(any(), anyString()))
                .thenThrow(ToolException.forbidden("You do not have permission to access this student."));
        ToolException ex = assertThrows(ToolException.class, () -> guard.planReschedule(caller,
                Map.of("session_id", "S100")));
        assertEquals(ToolErrorCode.FORBIDDEN, ex.getCode());
    }
}
