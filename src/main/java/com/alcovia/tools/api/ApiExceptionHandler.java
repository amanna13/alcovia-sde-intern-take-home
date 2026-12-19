package com.alcovia.tools.api;

import com.alcovia.tools.error.ToolErrorCode;
import com.alcovia.tools.error.ToolException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Map;

/**
 * Converts every failure into the contract error envelope. Stack traces and internal
 * details are never included in responses.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ToolException.class)
    public ResponseEntity<Map<String, Object>> handleToolException(ToolException ex) {
        return ResponseEntity.ok(Responses.error(ex.getCode(), ex.getMessage()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.ok(Responses.error(ToolErrorCode.INVALID_REQUEST, "Request body must be valid JSON."));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> handleMediaType(HttpMediaTypeNotSupportedException ex) {
        return ResponseEntity.ok(Responses.error(ToolErrorCode.INVALID_REQUEST, "Content-Type must be application/json."));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNoResource(NoResourceFoundException ex) {
        return ResponseEntity.ok(Responses.error(ToolErrorCode.NOT_FOUND, "Unknown tool."));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(Exception ex) {
        log.error("Unhandled error while processing request", ex);
        return ResponseEntity.ok(Responses.error(ToolErrorCode.INVALID_REQUEST, "The request could not be processed."));
    }
}
