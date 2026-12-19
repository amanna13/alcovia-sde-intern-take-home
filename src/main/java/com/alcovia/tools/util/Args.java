package com.alcovia.tools.util;

import com.alcovia.tools.error.ToolException;

import java.util.Map;

public final class Args {

    private Args() {
    }

    public static String requireString(Map<String, Object> args, String name) {
        Object value = args == null ? null : args.get(name);
        if (value == null) {
            throw ToolException.invalidRequest("Missing required argument: " + name + ".");
        }
        if (!(value instanceof String str)) {
            throw ToolException.invalidRequest("Argument '" + name + "' must be a string.");
        }
        String trimmed = str.trim();
        if (trimmed.isEmpty()) {
            throw ToolException.invalidRequest("Argument '" + name + "' must not be empty.");
        }
        return trimmed;
    }

    public static String optionalString(Map<String, Object> args, String name) {
        Object value = args == null ? null : args.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String str)) {
            throw ToolException.invalidRequest("Argument '" + name + "' must be a string.");
        }
        return str;
    }

    public static String trimmedOrNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
