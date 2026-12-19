package com.alcovia.tools.security;

import com.alcovia.tools.error.ToolErrorCode;
import com.alcovia.tools.error.ToolException;
import com.alcovia.tools.model.Caller;
import com.alcovia.tools.model.Coach;
import com.alcovia.tools.model.Parent;
import com.alcovia.tools.model.Role;
import com.alcovia.tools.model.Student;
import com.alcovia.tools.storage.DataStore;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthorizationServiceTest {

    private Student student(String id, String coachId, List<String> parents, String status) {
        return new Student(id, "Name " + id, 9, coachId, parents, status, "2026-01-01", "+91-000");
    }

    @Test
    void authenticateValidatesCallerIdentityAndRole() {
        DataStore store = mock(DataStore.class);
        when(store.findStudent("ST001")).thenReturn(Optional.of(student("ST001", "C01", List.of("P001"), "active")));
        AuthorizationService auth = new AuthorizationService(store);

        Caller caller = auth.authenticate("ST001", "teen");
        assertEquals(Role.TEEN, caller.role());
        assertErrorCode("forbidden", () -> auth.authenticate("ST001", "parent"));
        assertErrorCode("forbidden", () -> auth.authenticate("ST001", "admin"));
        assertErrorCode("invalid_request", () -> auth.authenticate(" ", "teen"));
        assertErrorCode("invalid_request", () -> auth.authenticate("ST001", null));
    }

    @Test
    void parentAccessUsesBothRelationshipDirections() {
        DataStore store = mock(DataStore.class);
        Student st008 = student("ST008", "C01", List.of("P006", "P007"), "active");
        when(store.findStudent("ST008")).thenReturn(Optional.of(st008));
        when(store.findParent("P006")).thenReturn(Optional.of(new Parent("P006", "Anil", List.of("ST008"), null, null)));
        when(store.findParent("P007")).thenReturn(Optional.of(new Parent("P007", "Divya", List.of(), null, null)));
        when(store.findParent("P001")).thenReturn(Optional.of(new Parent("P001", "Other", List.of("ST001"), null, null)));
        AuthorizationService auth = new AuthorizationService(store);

        assertTrue(auth.canAccessStudent(new Caller("P006", Role.PARENT), st008));
        assertTrue(auth.canAccessStudent(new Caller("P007", Role.PARENT), st008));
        assertFalse(auth.canAccessStudent(new Caller("P001", Role.PARENT), st008));
    }

    @Test
    void coachAccessRequiresTrustedAssignmentOnBothSides() {
        DataStore store = mock(DataStore.class);
        Student st001 = student("ST001", "C01", List.of("P001"), "active");
        when(store.findCoach("C01")).thenReturn(Optional.of(new Coach("C01", "Ritu", null, List.of("ST001", "ST002"))));
        when(store.findCoach("C02")).thenReturn(Optional.of(new Coach("C02", "Dev", null, List.of("ST003"))));
        AuthorizationService auth = new AuthorizationService(store);

        assertTrue(auth.canAccessStudent(new Caller("C01", Role.COACH), st001));
        assertFalse(auth.canAccessStudent(new Caller("C02", Role.COACH), st001));
        // Coach record mismatch (student.coach_id says C01 but coach list omits ST001) denies access
        when(store.findCoach("C03")).thenReturn(Optional.of(new Coach("C03", "Other", null, List.of("ST999"))));
        Student stWithC03 = student("ST001", "C03", List.of("P001"), "active");
        assertFalse(auth.canAccessStudent(new Caller("C03", Role.COACH), stWithC03));
    }

    @Test
    void missingOrUnknownCoachNeedsClarification() {
        DataStore store = mock(DataStore.class);
        when(store.findCoach("C01")).thenReturn(Optional.empty());
        AuthorizationService auth = new AuthorizationService(store);

        assertErrorCode("needs_clarification", () -> auth.requireAssignedCoach(student("ST009", null, List.of(), "active")));
        assertErrorCode("needs_clarification", () -> auth.requireAssignedCoach(student("ST009", " ", List.of(), "active")));
        assertErrorCode("needs_clarification", () -> auth.requireAssignedCoach(student("ST009", "C01", List.of(), "active")));
    }

    private void assertErrorCode(String expected, Runnable action) {
        ToolException ex = assertThrows(ToolException.class, action::run);
        assertEquals(expected, ex.getCode().value());
        assertEquals(ToolErrorCode.valueOf(expected.toUpperCase()), ex.getCode());
    }
}
