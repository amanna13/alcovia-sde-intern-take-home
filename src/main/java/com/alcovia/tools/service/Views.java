package com.alcovia.tools.service;

import com.alcovia.tools.model.SessionRecord;
import com.alcovia.tools.model.Student;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Presentation views for public API responses. Sensitive fields (internal notes,
 * phone numbers, parent links) are deliberately never exposed here.
 */
public final class Views {

    private Views() {
    }

    public static Map<String, Object> studentSummary(Student student) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("student_id", student.student_id());
        view.put("name", student.name() == null ? null : student.name().trim());
        view.put("grade", student.grade());
        view.put("coach_id", student.coach_id());
        view.put("status", student.status());
        return view;
    }

    public static Map<String, Object> sessionView(SessionRecord session) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("session_id", session.session_id());
        view.put("student_id", session.student_id());
        view.put("type", session.type());
        view.put("mentor_name", session.mentor_name());
        view.put("start", session.start());
        view.put("duration_min", session.duration_min());
        view.put("status", session.status());
        String summary = session.summary_for_family();
        view.put("summary", summary == null || summary.isBlank() ? null : summary);
        return view;
    }
}
