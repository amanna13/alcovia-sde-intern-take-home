package com.alcovia.tools.service;

import com.alcovia.tools.error.ToolException;
import com.alcovia.tools.model.Caller;
import com.alcovia.tools.registry.ToolRegistry;
import com.alcovia.tools.security.AuthorizationService;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * Routes a tool invocation to the matching service after authenticating the caller.
 * Read tools return data maps; action tools run through {@link ActionExecutor}.
 */
@Service
public class ToolDispatcher {

    private final ToolRegistry toolRegistry;
    private final AuthorizationService authorizationService;
    private final ReadToolsService readToolsService;
    private final ActionGuard actionGuard;
    private final ActionExecutor actionExecutor;

    public ToolDispatcher(ToolRegistry toolRegistry,
                          AuthorizationService authorizationService,
                          ReadToolsService readToolsService,
                          ActionGuard actionGuard,
                          ActionExecutor actionExecutor) {
        this.toolRegistry = toolRegistry;
        this.authorizationService = authorizationService;
        this.readToolsService = readToolsService;
        this.actionGuard = actionGuard;
        this.actionExecutor = actionExecutor;
    }

    public Object execute(String toolName, String callerId, String role, Map<String, Object> args, String idempotencyKey) {
        if (toolName == null || !toolRegistry.contains(toolName)) {
            throw ToolException.notFound("Unknown tool.");
        }
        Caller caller = authorizationService.authenticate(callerId, role);
        Map<String, Object> safeArgs = args == null ? Map.of() : args;
        return switch (toolName) {
            case "list_students" -> readToolsService.listStudents(caller, safeArgs);
            case "get_roadmap" -> readToolsService.getRoadmap(caller, safeArgs);
            case "list_sessions" -> readToolsService.listSessions(caller, safeArgs);
            case "get_progress" -> readToolsService.getProgress(caller, safeArgs);
            case "search_faqs" -> readToolsService.searchFaqs(caller, safeArgs);
            case "reschedule_session" -> actionExecutor.execute(toolName, caller, safeArgs, idempotencyKey,
                    () -> actionGuard.planReschedule(caller, safeArgs));
            case "escalate_to_coach" -> actionExecutor.execute(toolName, caller, safeArgs, idempotencyKey,
                    () -> actionGuard.planEscalation(caller, safeArgs));
            case "log_feedback" -> actionExecutor.execute(toolName, caller, safeArgs, idempotencyKey,
                    () -> actionGuard.planFeedback(caller, safeArgs));
            default -> throw ToolException.notFound("Unknown tool.");
        };
    }
}
