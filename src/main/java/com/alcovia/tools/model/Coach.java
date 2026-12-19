package com.alcovia.tools.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Coach(
        String coach_id,
        String name,
        String email,
        java.util.List<String> student_ids) {
}
