package com.alcovia.tools.api;

import com.alcovia.tools.error.ToolException;
import com.alcovia.tools.registry.ToolRegistry;
import com.alcovia.tools.service.ToolDispatcher;
import com.alcovia.tools.storage.DataStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class ToolController {

    private final ToolDispatcher dispatcher;
    private final ToolRegistry toolRegistry;
    private final DataStore dataStore;
    private final ObjectMapper mapper;

    public ToolController(ToolDispatcher dispatcher,
                          ToolRegistry toolRegistry,
                          DataStore dataStore,
                          ObjectMapper mapper) {
        this.dispatcher = dispatcher;
        this.toolRegistry = toolRegistry;
        this.dataStore = dataStore;
        this.mapper = mapper;
    }

    @GetMapping("/tools")
    public Map<String, Object> listTools() {
        return Responses.success(Map.of("tools", toolRegistry.definitions()));
    }

    @PostMapping("/tools/{toolName}")
    public Map<String, Object> invokeTool(@PathVariable String toolName,
                                          @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                          @RequestBody(required = false) JsonNode body) {
        if (body == null || !body.isObject()) {
            throw ToolException.invalidRequest("Request body must be a JSON object.");
        }
        String callerId = requiredText(body, "caller_id");
        String role = requiredText(body, "role");
        Map<String, Object> args = parseArgs(body.get("args"));
        Object data = dispatcher.execute(toolName, callerId, role, args, idempotencyKey);
        return Responses.success(data);
    }

    @PostMapping("/reset")
    public Map<String, Object> reset() {
        dataStore.reset();
        return Responses.success(Map.of("reset", true));
    }

    private static String requiredText(JsonNode body, String field) {
        JsonNode node = body.get(field);
        if (node == null || node.isNull()) {
            throw ToolException.invalidRequest("Missing required field: " + field + ".");
        }
        if (!node.isString()) {
            throw ToolException.invalidRequest("Field '" + field + "' must be a string.");
        }
        return node.asString();
    }

    private Map<String, Object> parseArgs(JsonNode argsNode) {
        if (argsNode == null || argsNode.isNull()) {
            return new LinkedHashMap<>();
        }
        if (!argsNode.isObject()) {
            throw ToolException.invalidRequest("Field 'args' must be a JSON object.");
        }
        return mapper.convertValue(argsNode, new TypeReference<LinkedHashMap<String, Object>>() {
        });
    }
}
