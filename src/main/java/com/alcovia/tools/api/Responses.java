package com.alcovia.tools.api;

import com.alcovia.tools.error.ToolErrorCode;

import java.util.LinkedHashMap;
import java.util.Map;

public final class Responses {

    private Responses() {
    }

    public static Map<String, Object> success(Object data) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ok", true);
        response.put("data", data);
        return response;
    }

    public static Map<String, Object> error(ToolErrorCode code, String message) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code.value());
        error.put("message", message);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ok", false);
        response.put("error", error);
        return response;
    }
}
