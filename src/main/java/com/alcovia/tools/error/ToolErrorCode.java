package com.alcovia.tools.error;

import com.fasterxml.jackson.annotation.JsonValue;

public enum ToolErrorCode {
    FORBIDDEN("forbidden"),
    NOT_FOUND("not_found"),
    INVALID_REQUEST("invalid_request"),
    NEEDS_CLARIFICATION("needs_clarification");

    private final String value;

    ToolErrorCode(String value) {
        this.value = value;
    }

    @JsonValue
    public String value() {
        return value;
    }
}
