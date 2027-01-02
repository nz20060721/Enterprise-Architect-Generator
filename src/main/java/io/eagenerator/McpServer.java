package io.eagenerator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.eagenerator.ModelInput.JSON;

final class McpServer {
    private static final String PROTOCOL = "2025-06-18";
    private static final Set<String> PROTOCOLS = Set.of("2024-11-05", "2025-03-26", PROTOCOL, "2025-11-25");

    private enum Mode { INPUT, OUTPUT, OPTIONAL_INPUT, OPTIONAL_OUTPUT, VALUE, OPTIONAL_VALUE, OPTIONAL_FILE }

    private record Argument(String name, Mode mode) {}

    private record Tool(String command, String description, List<Argument> arguments) {
        String name() { return "ea_" + command.replace('-', '_'); }

        ObjectNode schema() {
            var schema = JSON.createObjectNode().put("type", "object").put("additionalProperties", false);
            var properties = schema.putObject("properties");
            var required = schema.putArray("required");
            for (Argument argument : arguments) {
                boolean value = argument.mode() == Mode.VALUE || argument.mode() == Mode.OPTIONAL_VALUE;
                var property = properties.putObject(argument.name()).put("type", "string")
                        .put("description", value ? "Option " + argument.name() : "A " + argument.name() + " path inside the configured workspace.");
                if (argument.name().equals("language")) {
                    var choices = property.putArray("enum"); SourceAnalyzer.LANGUAGES.forEach(choices::add);
                }
                if (argument.mode() == Mode.INPUT || argument.mode() == Mode.OUTPUT || argument.mode() == Mode.VALUE) required.add(argument.name());
            }
            return schema;
        }
    }

    private static Argument in(String name) { return new Argument(name, Mode.INPUT); }
    private static Argument out(String name) { return new Argument(name, Mode.OUTPUT); }
    private static Tool tool(String command, String description, Argument... arguments) {
        return new Tool(command, description, List.of(arguments));
    }

    private static Tool renderTool(String command, String description) {
        var arguments = new ArrayList<Argument>();
        arguments.add(in("input"));
        if (command.equals("render")) arguments.add(out("output"));
        for (String name : List.of("diagram", "diagramId", "layout", "routing", "theme", "format"))
            arguments.add(new Argument(name, Mode.OPTIONAL_VALUE));
        return new Tool(command, description, arguments);
    }

    private static final List<Tool> TOOLS = List.of(
            tool("capabilities", "Discover supported formats, commands and diagram kinds."),
            tool("analyze", "Statically parse source text into IR v2; no project code is executed. Optionally save a new model file.", in("source"),
                    new Argument("language", Mode.VALUE), new Argument("projectId", Mode.OPTIONAL_VALUE), new Argument("output", Mode.OPTIONAL_FILE)),
            tool("sync", "Preview an EAP/QEA/QEAX source sync using the previous source IR. Review the returned revision-bound patch before using ea_update.",
                    in("source"), new Argument("language", Mode.VALUE), in("baseline"), in("project"), new Argument("review", Mode.OPTIONAL_INPUT)),
            tool("validate", "Validate a JSON model and return its canonical form.", in("model")),
            tool("generate", "Generate an EA project from a JSON model and a blank template, optionally reusing node positions and sizes from layoutFrom.",
                    in("model"), in("template"), out("output"), new Argument("layoutFrom", Mode.OPTIONAL_INPUT)),
            tool("list-diagrams", "List IDs and package paths for a model or project.", in("input")),
            renderTool("render", "Create a new local diagram file or directory."),
            renderTool("render-check", "Inspect geometry without writing output."),
            tool("inspect", "Read EA diagram names, types and package IDs.", in("project")),
            tool("query", "Read shared model definitions, memberships and native GUIDs.", in("project")),
            tool("check", "Validate portable model references and report layout quality indicators.", in("project")),
            tool("export", "Export accessible user tables and the current project revision.", in("project")),
            tool("diff", "Compare two projects or two JSON models, or compare a project with a JSON model.", in("before"), in("after")),
            tool("update", "Validate a guarded patch. Supply a new backup path to apply it.", in("project"), in("patch"),
                    new Argument("backup", Mode.OPTIONAL_OUTPUT)),
            tool("rollback", "Revert a committed patch using its receipt and an unused backup path.",
                    in("project"), in("receipt"), out("backup")),
            tool("xmi-import", "Read supported UML XMI and return canonical JSON.", in("xmi")),
            tool("xmi-export", "Export a supported structural UML model or EA project to XMI.", in("model"), out("output"))
    );

    static List<String> commands() {
        var commands = new ArrayList<>(TOOLS.stream().map(Tool::command).toList());
        commands.add("mcp");
        return commands;
    }

    private final Path workspace;
    private boolean initialized;
    private boolean ready;

    private McpServer(Path workspace) throws IOException {
        this.workspace = workspace.toRealPath();
        if (!Files.isDirectory(this.workspace)) throw new IOException("MCP workspace must be an existing directory.");
    }

    static void serve(Path workspace, InputStream stdin, OutputStream stdout) throws IOException {
        var server = new McpServer(workspace);
        var input = new BufferedReader(new InputStreamReader(stdin, StandardCharsets.UTF_8));
        var output = new PrintStream(stdout, true, StandardCharsets.UTF_8);
        for (String line; (line = input.readLine()) != null; ) {
            JsonNode response = server.message(line);
            if (response != null) output.println(JSON.writeValueAsString(response));
            if (output.checkError()) throw new IOException("MCP output closed.");
        }
    }

    private ObjectNode message(String line) {
        JsonNode request;
        try {
            request = JSON.readTree(line);
        } catch (IOException e) {
            return error(JSON.nullNode(), -32700, "Parse error");
        }
        if (request == null || !request.isObject() || !"2.0".equals(request.path("jsonrpc").asText())) {
            return error(JSON.nullNode(), -32600, "Invalid request");
        }
        JsonNode id = request.path("id");
        JsonNode method = request.path("method");
        if (!method.isTextual() || !(id.isMissingNode() || id.isTextual() || id.isIntegralNumber())) {
            return error(JSON.nullNode(), -32600, "Invalid request");
        }
        String name = method.asText();
        if (id.isMissingNode()) {
            if (initialized && name.equals("notifications/initialized")) ready = true;
            return null;
        }
        JsonNode params = request.path("params");
        try {
            Object result = switch (name) {
                case "initialize" -> initialize(params);
                case "ping" -> Map.of();
                case "tools/list" -> {
                    if (!ready) yield null;
                    yield Map.of("tools", TOOLS.stream().map(tool -> Map.of(
                            "name", tool.name(), "description", tool.description(), "inputSchema", tool.schema())).toList());
                }
                case "tools/call" -> ready ? call(params) : null;
                default -> null;
            };
            if (result == null) return error(id, -32601, "Method not available: " + name);
            return response(id).set("result", JSON.valueToTree(result));
        } catch (IllegalArgumentException e) {
            return error(id, -32602, e.getMessage());
        }
    }

    private Map<String, ?> initialize(JsonNode params) {
        if (initialized || !params.path("protocolVersion").isTextual()) {
            throw new IllegalArgumentException("Expected one initialize request with a protocolVersion.");
        }
        String requested = params.path("protocolVersion").asText();
        initialized = true;
        return Map.of("protocolVersion", PROTOCOLS.contains(requested) ? requested : PROTOCOL,
                "capabilities", Map.of("tools", Map.of()), "serverInfo", Map.of("name", "ea-generator", "version", Main.VERSION));
    }

    private Map<String, ?> call(JsonNode params) {
        Tool tool = TOOLS.stream().filter(item -> item.name().equals(params.path("name").asText())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown tool."));
        JsonNode values = params.path("arguments");
        if (!values.isMissingNode() && !values.isObject()) throw new IllegalArgumentException("Expected arguments object.");
        for (Iterator<String> fields = values.fieldNames(); fields.hasNext(); ) {
            String field = fields.next();
            if (tool.arguments().stream().noneMatch(arg -> arg.name().equals(field))) {
                throw new IllegalArgumentException("Unknown argument: " + field);
            }
        }
        List<String> command = new ArrayList<>(List.of(tool.command(), "--json"));
        try {
            for (Argument arg : tool.arguments()) {
                JsonNode value = values.path(arg.name());
                if (arg.mode() == Mode.OPTIONAL_OUTPUT && value.isMissingNode()) {
                    command.add("--dry-run");
                    continue;
                }
                if ((arg.mode() == Mode.OPTIONAL_INPUT || arg.mode() == Mode.OPTIONAL_VALUE || arg.mode() == Mode.OPTIONAL_FILE) && value.isMissingNode()) continue;
                if (!value.isTextual() || value.asText().isBlank()) {
                    throw new IllegalArgumentException(arg.name() + " must be a nonempty path.");
                }
                if (tool.command().startsWith("render") && !arg.name().equals("input")) {
                    if (value.asText().startsWith("--")) throw new IllegalArgumentException("Unexpected option");
                    command.add(arg.name().equals("diagramId") ? "--diagram-id" : "--" + arg.name());
                }
                if ("backup".equals(arg.name())) command.add("--backup");
                if ("generate".equals(tool.command()) && !"model".equals(arg.name())) {
                    command.add("layoutFrom".equals(arg.name()) ? "--layout-from" : "--" + arg.name());
                }
                if (List.of("analyze", "sync").contains(tool.command()) && !arg.name().equals("source")) {
                    command.add(arg.name().equals("projectId") ? "--project-id" : "--" + arg.name());
                }
                if (arg.mode() == Mode.VALUE || arg.mode() == Mode.OPTIONAL_VALUE) command.add(value.asText());
                else command.add(resolve(value.asText(), arg.mode()).toString());
            }
            if (tool.command().equals("sync")) command.add("--dry-run");
            var bytes = new ByteArrayOutputStream();
            var output = new PrintStream(bytes, true, StandardCharsets.UTF_8);
            int exit = Main.run(command.toArray(String[]::new), output, output);
            String payload = bytes.toString(StandardCharsets.UTF_8).strip();
            if (tool.command().startsWith("render") || tool.command().equals("list-diagrams")) {
                var structured = JSON.readTree(payload);
                if (payload.length() > 65536 && structured.path("result") instanceof ObjectNode report) {
                    report.remove(List.of("diagrams", "diagnostics"));
                    report.put("truncated", true);
                    payload = JSON.writeValueAsString(structured);
                }
                return Map.of("isError", exit != 0, "structuredContent", structured,
                        "content", List.of(Map.of("type","text","text",payload)));
            }
            return Map.of("isError", exit != 0, "content", List.of(Map.of("type", "text", "text", payload)));
        } catch (IOException e) {
            return Map.of("isError", true, "content", List.of(Map.of("type", "text", "text", e.getMessage())));
        }
    }

    private Path resolve(String value, Mode mode) throws IOException {
        Path path = workspace.resolve(value).normalize();
        if (!path.startsWith(workspace) || path.equals(workspace)) {
            throw new IOException("Path is outside the MCP workspace.");
        }
        Path real = mode == Mode.INPUT || mode == Mode.OPTIONAL_INPUT
                ? path.toRealPath() : path.getParent().toRealPath().resolve(path.getFileName());
        if (!real.startsWith(workspace) || Files.isSymbolicLink(real)) {
            throw new IOException("Path resolves outside the MCP workspace or is a symbolic link.");
        }
        return real;
    }

    private static ObjectNode response(JsonNode id) {
        return JSON.createObjectNode().put("jsonrpc", "2.0").set("id", id);
    }

    private static ObjectNode error(JsonNode id, int code, String message) {
        return response(id).set("error", JSON.createObjectNode().put("code", code).put("message", message));
    }
}
