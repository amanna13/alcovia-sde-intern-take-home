package com.alcovia.tools.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ProgressLog(
        String log_id,
        String student_id,
        String date,
        String text,
        String logged_by) {
}
