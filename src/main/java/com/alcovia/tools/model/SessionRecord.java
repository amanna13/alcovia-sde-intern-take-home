package com.alcovia.tools.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SessionRecord(
        String session_id,
        String student_id,
        String mentor_id,
        String mentor_name,
        String type,
        String start,
        Integer duration_min,
        String status,
        String internal_note,
        String summary_for_family) {
}
