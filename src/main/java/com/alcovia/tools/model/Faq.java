package com.alcovia.tools.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Faq(
        String faq_id,
        String question,
        String answer,
        String category,
        String updated_at,
        String audience) {
}
