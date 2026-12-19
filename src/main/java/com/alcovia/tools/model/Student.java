package com.alcovia.tools.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Student(
        String student_id,
        String name,
        Integer grade,
        String coach_id,
        java.util.List<String> parent_ids,
        String status,
        String joined_on,
        String phone) {
}
