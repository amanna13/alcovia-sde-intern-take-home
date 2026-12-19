package com.alcovia.tools.model;

public enum Role {
    TEEN("teen"),
    PARENT("parent"),
    COACH("coach");

    private final String value;

    Role(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static Role fromString(String raw) {
        if (raw == null) {
            return null;
        }
        for (Role role : values()) {
            if (role.value.equals(raw)) {
                return role;
            }
        }
        return null;
    }
}
