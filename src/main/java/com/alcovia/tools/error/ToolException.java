package com.alcovia.tools.error;

public class ToolException extends RuntimeException {

    private final ToolErrorCode code;

    public ToolException(ToolErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    public ToolErrorCode getCode() {
        return code;
    }

    public static ToolException forbidden(String message) {
        return new ToolException(ToolErrorCode.FORBIDDEN, message);
    }

    public static ToolException notFound(String message) {
        return new ToolException(ToolErrorCode.NOT_FOUND, message);
    }

    public static ToolException invalidRequest(String message) {
        return new ToolException(ToolErrorCode.INVALID_REQUEST, message);
    }

    public static ToolException needsClarification(String message) {
        return new ToolException(ToolErrorCode.NEEDS_CLARIFICATION, message);
    }
}
