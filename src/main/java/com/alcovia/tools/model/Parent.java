package com.alcovia.tools.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Parent(
        String parent_id,
        String name,
        java.util.List<String> student_ids,
        String phone,
        String email) {
}
