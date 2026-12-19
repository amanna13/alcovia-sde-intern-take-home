package com.alcovia.tools.security;

import com.alcovia.tools.error.ToolException;
import com.alcovia.tools.model.Caller;
import com.alcovia.tools.model.Coach;
import com.alcovia.tools.model.Parent;
import com.alcovia.tools.model.Role;
import com.alcovia.tools.model.Student;
import com.alcovia.tools.storage.DataStore;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Single source of truth for caller authentication and student-level authorization.
 * Relationships are always resolved from the trusted dataset, never from request input.
 */
@Service
public class AuthorizationService {

    private static final String GENERIC_DENIAL = "Caller is not authorized.";

    private final DataStore dataStore;

    public AuthorizationService(DataStore dataStore) {
        this.dataStore = dataStore;
    }

    public Caller authenticate(String callerId, String roleRaw) {
        if (callerId == null || callerId.isBlank()) {
            throw ToolException.invalidRequest("caller_id is required.");
        }
        if (roleRaw == null || roleRaw.isBlank()) {
            throw ToolException.invalidRequest("role is required.");
        }
        Role role = Role.fromString(roleRaw);
        if (role == null) {
            throw ToolException.forbidden(GENERIC_DENIAL);
        }
        String id = callerId;
        boolean exists = switch (role) {
            case TEEN -> dataStore.findStudent(id).isPresent();
            case PARENT -> dataStore.findParent(id).isPresent();
            case COACH -> dataStore.findCoach(id).isPresent();
        };
        if (!exists) {
            throw ToolException.forbidden(GENERIC_DENIAL);
        }
        return new Caller(id, role);
    }

    public Student requireStudentAccess(Caller caller, String studentId) {
        if (studentId == null || studentId.isBlank()) {
            throw ToolException.invalidRequest("Argument 'student_id' must not be empty.");
        }
        Student student = dataStore.findStudent(studentId.trim())
                .orElseThrow(() -> ToolException.notFound("Student not found."));
        if (!canAccessStudent(caller, student)) {
            throw ToolException.forbidden("You do not have permission to access this student.");
        }
        return student;
    }

    public boolean canAccessStudent(Caller caller, Student student) {
        if (caller == null || student == null) {
            return false;
        }
        return switch (caller.role()) {
            case TEEN -> caller.callerId().equals(student.student_id());
            case PARENT -> parentCanAccess(caller.callerId(), student);
            case COACH -> coachCanAccess(caller.callerId(), student);
        };
    }

    public List<Student> accessibleStudents(Caller caller) {
        return dataStore.findStudents().stream()
                .filter(student -> canAccessStudent(caller, student))
                .toList();
    }

    public Coach requireAssignedCoach(Student student) {
        String coachId = student.coach_id() == null ? null : student.coach_id().trim();
        if (coachId == null || coachId.isEmpty()) {
            throw ToolException.needsClarification("No coach is assigned to this student.");
        }
        return dataStore.findCoach(coachId)
                .orElseThrow(() -> ToolException.needsClarification("No assigned coach record was found for this student."));
    }

    private boolean parentCanAccess(String parentId, Student student) {
        Parent parent = dataStore.findParent(parentId).orElse(null);
        if (parent == null) {
            return false;
        }
        boolean listedOnParent = parent.student_ids() != null
                && parent.student_ids().contains(student.student_id());
        boolean listedOnStudent = student.parent_ids() != null
                && student.parent_ids().contains(parentId);
        return listedOnParent || listedOnStudent;
    }

    private boolean coachCanAccess(String coachId, Student student) {
        Coach coach = dataStore.findCoach(coachId).orElse(null);
        if (coach == null) {
            return false;
        }
        boolean listedOnStudent = coachId.equals(student.coach_id());
        boolean listedOnCoach = coach.student_ids() == null || coach.student_ids().contains(student.student_id());
        return listedOnStudent && listedOnCoach;
    }
}
