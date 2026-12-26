package io.eagenerator;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static io.eagenerator.ModelInput.JSON;
import static io.eagenerator.UmlModel.*;

final class RepositoryModel {
    private final ProjectSnapshot snapshot;
    private final Map<Long, JsonNode> packages;
    private final Map<Long, JsonNode> objects;
    private final Map<Long, JsonNode> connectors;
    private final Map<Long, List<JsonNode>> placements;
    private final Map<Long, List<JsonNode>> links;
    private final Map<Long, List<JsonNode>> diagramConnectors;
    private final Map<Long, List<JsonNode>> attributes;
    private final Map<Long, List<JsonNode>> operations;
    private final Map<Long, List<JsonNode>> parameters;

    RepositoryModel(ProjectSnapshot snapshot) {
        this.snapshot = snapshot;
        packages = index("t_package", "package_id");
        objects = index("t_object", "object_id");
        connectors = index("t_connector", "connector_id");
        placements = group("t_diagramobjects", "diagram_id");
        links = group("t_diagramlinks", "diagramid");
        diagramConnectors = group("t_connector", "diagramid");
        attributes = group("t_attribute", "object_id");
        operations = group("t_operation", "object_id");
        parameters = group("t_operationparams", "operationid");
    }

    static UmlModel project(ProjectSnapshot snapshot) throws IOException {
        return new RepositoryModel(snapshot).read();
    }

    static Map<List<String>, String> diagramGuids(ProjectSnapshot snapshot) {
        Map<List<String>, String> result = new HashMap<>();
        for (var diagram : snapshot.rows("t_diagram")) {
            JsonNode owner = snapshot.rows("t_package").stream()
                    .filter(row -> number(row, "package_id") == number(diagram, "package_id")).findFirst().orElse(null);
            if (owner == null) continue;
            String guid = text(diagram, "ea_guid");
            String name = text(diagram, "name");
            String packageName = text(owner, "name");
            if (guid != null && name != null && packageName != null) {
                result.put(List.of(packageName, name), guid);
            }
        }
        return result;
    }

    private UmlModel read() throws IOException {
        var roots = packages.values().stream().filter(row -> number(row, "parent_id") == 0).toList();
        if (roots.size() != 1) throw unsupported("The portable IR requires one root package.");
        var diagrams = new ArrayList<Diagram>();
        for (var diagram : ordered(snapshot.rows("t_diagram"), "diagram_id")) diagrams.add(readDiagram(diagram));
        var model = new UmlModel(VERSION, PROJECT, text(roots.get(0), "name"), diagrams);
        try {
            return ModelInput.parse(JSON.valueToTree(model)).model();
        } catch (CliFailure e) {
            throw unsupported("Project cannot be represented by IR v1: " + e.getMessage());
        }
    }

    private Diagram readDiagram(JsonNode row) {
        long diagramId = number(row, "diagram_id");
        String diagramName = text(row, "name");
        DiagramKind kind = DiagramKind.fromEaType(text(row, "diagram_type"));
        if (kind == null) throw unsupported("Unsupported EA diagram type in " + diagramName);
        JsonNode pkg = packages.get(number(row, "package_id"));
        if (pkg == null) throw unsupported("Missing package in " + diagramName);
        var shown = new LinkedHashSet<Long>();
        for (var placement : ordered(placements.getOrDefault(diagramId, List.of()), "sequence")) {
            if (!shown.add(number(placement, "object_id"))) {
                throw unsupported("Repeated placement of an element in " + diagramName);
            }
        }
        var edges = new LinkedHashSet<JsonNode>();
        var hidden = new java.util.HashSet<Long>();
        for (var link : links.getOrDefault(diagramId, List.of())) {
            long id = number(link, "connectorid");
            if (truth(link.path("hidden"))) {
                hidden.add(id);
                continue;
            }
            JsonNode edge = connectors.get(id);
            if (edge == null) throw unsupported("Missing diagram connector in " + diagramName);
            edges.add(edge);
        }
        for (var edge : diagramConnectors.getOrDefault(diagramId, List.of())) {
            if (!hidden.contains(number(edge, "connector_id"))) edges.add(edge);
        }
        for (var edge : diagramConnectors.getOrDefault(0L, List.of())) {
            if (shown.contains(number(edge, "start_object_id")) && shown.contains(number(edge, "end_object_id"))
                    && !hidden.contains(number(edge, "connector_id"))) edges.add(edge);
        }
        var edgeOrder = kind == DiagramKind.SEQUENCE_DIAGRAM ? "seqno" : "connector_id";
        var elements = shown.stream().map(id -> readElement(id, kind, edges, shown)).toList();
        var relationships = ordered(new ArrayList<>(edges), edgeOrder).stream()
                .map(edge -> readEdge(edge, shown, kind)).toList();
        return new Diagram(kind.id, text(pkg, "name"), diagramName, elements, relationships);
    }

    Element readElement(long id, DiagramKind diagram, Iterable<JsonNode> edges, java.util.Set<Long> shown) {
        JsonNode object = objects.get(id);
        if (object == null) throw unsupported("Missing placed element " + id);
        String type = text(object, "object_type");
        int subtype = (int) number(object, "ntype");
        String kind = null;
        if ("Synchronization".equals(type) && diagram == DiagramKind.ACTIVITY_DIAGRAM) {
            int incoming = 0;
            int outgoing = 0;
            for (var edge : edges) {
                if (number(edge, "start_object_id") == id) outgoing++;
                if (number(edge, "end_object_id") == id) incoming++;
            }
            kind = outgoing > incoming ? "fork" : "join";
        } else if ("Object".equals(type) && diagram == DiagramKind.SEQUENCE_DIAGRAM) {
            kind = "lifeline";
        } else {
            for (String candidate : diagram.elementKinds) {
                var nativeType = NativeUml.node(diagram, candidate);
                if (nativeType.name().equals(type) && nativeType.subtype() == subtype && !"record".equals(candidate)) kind = candidate;
            }
        }
        if (CLASS.equals(kind) && "record".equalsIgnoreCase(text(object, "stereotype"))) kind = "record";
        if (kind == null) throw unsupported("Unsupported EA element " + type + "/" + subtype);
        List<Attribute> fields = ordered(attributes.getOrDefault(id, List.of()), "pos").stream()
                .map(field -> new Attribute(text(field, "name"), text(field, "type"))).toList();
        List<Operation> methods = ordered(operations.getOrDefault(id, List.of()), "pos").stream()
                .map(op -> new Operation(text(op, "name"), text(op, "type"),
                        nullIfEmpty(ordered(parameters.getOrDefault(number(op, "operationid"), List.of()), "pos").stream()
                                .map(param -> new Parameter(text(param, "name"), text(param, "type"))).toList()))).toList();
        String lane = null;
        long parent = number(object, "parentid");
        if (diagram == DiagramKind.ACTIVITY_DIAGRAM && shown.contains(parent)) {
            JsonNode owner = objects.get(parent);
            if (owner != null && "ActivityPartition".equals(text(owner, "object_type"))) lane = guid(owner);
        }
        return new Element(guid(object), kind, text(object, "name"), text(object, "note"),
                nullIfEmpty(fields), nullIfEmpty(methods), lane, null);
    }

    Relationship readEdge(JsonNode edge, java.util.Set<Long> shown, DiagramKind diagram) {
        long source = number(edge, "start_object_id");
        long target = number(edge, "end_object_id");
        if (!shown.contains(source) || !shown.contains(target) || !objects.containsKey(source) || !objects.containsKey(target)) {
            throw unsupported("A diagram connector has an endpoint outside the diagram.");
        }
        String type = text(edge, "connector_type");
        String relationship = switch (Objects.toString(type, "")) {
            case "UseCase" -> switch (Objects.toString(text(edge, "subtype"), "")) {
                case "Includes" -> "include";
                case "Extends" -> "extend";
                default -> throw unsupported("Unsupported use case connector subtype.");
            };
            case "Sequence" -> truth(edge.path("pdata4")) ? "reply"
                    : "Asynchronous".equalsIgnoreCase(text(edge, "pdata1")) ? "asyncMessage" : "message";
            case "Aggregation" -> edge.path("destisaggregate").asInt() == 2 ? "composition" : "aggregation";
            default -> diagram.relationshipTypes.stream().filter(kind -> NativeUml.connector(kind).equals(type)).findFirst()
                    .orElseThrow(() -> unsupported("Unsupported EA connector: " + type));
        };
        boolean transition = "transition".equals(relationship);
        boolean flow = "controlFlow".equals(relationship) || "objectFlow".equals(relationship);
        boolean named = diagram == DiagramKind.CLASS_DIAGRAM || diagram == DiagramKind.DEPLOYMENT_DIAGRAM
                || diagram == DiagramKind.SEQUENCE_DIAGRAM;
        return new Relationship(relationship, guid(objects.get(source)), guid(objects.get(target)),
                named ? nonempty(edge, "name") : null,
                diagram == DiagramKind.CLASS_DIAGRAM ? nonempty(edge, "sourcecard") : null,
                diagram == DiagramKind.CLASS_DIAGRAM ? nonempty(edge, "destcard") : null,
                transition || flow ? nonempty(edge, "pdata2") : null,
                transition ? nonempty(edge, "pdata1") : null, transition ? nonempty(edge, "pdata3") : null);
    }

    private static String guid(JsonNode object) {
        String guid = nonempty(object, "ea_guid");
        if (guid == null) throw unsupported("Missing EA element GUID.");
        return guid;
    }

    static boolean truth(JsonNode value) {
        return value.asBoolean(false) || "1".equals(value.asText()) || "TRUE".equalsIgnoreCase(value.asText());
    }

    private static String nonempty(JsonNode row, String key) {
        String value = text(row, key);
        return value == null || value.isEmpty() ? null : value;
    }

    private static String text(JsonNode row, String key) {
        return row.path(key).textValue();
    }

    private static long number(JsonNode row, String key) {
        return row.path(key).asLong();
    }

    private static List<JsonNode> ordered(List<JsonNode> rows, String key) {
        return rows.stream().sorted(Comparator.comparingLong(row -> number(row, key))).toList();
    }

    private static <T> List<T> nullIfEmpty(List<T> list) {
        return list.isEmpty() ? null : list;
    }

    private Map<Long, JsonNode> index(String table, String id) {
        var result = new HashMap<Long, JsonNode>();
        for (var row : snapshot.rows(table)) {
            if (result.putIfAbsent(number(row, id), row) != null) throw unsupported("Duplicate local ID in " + table);
        }
        return result;
    }

    private Map<Long, List<JsonNode>> group(String table, String key) {
        var result = new HashMap<Long, List<JsonNode>>();
        for (var row : snapshot.rows(table)) result.computeIfAbsent(number(row, key), unused -> new ArrayList<>()).add(row);
        return result;
    }

    private static CliFailure unsupported(String message) {
        return new CliFailure(CliFailure.Code.UNSUPPORTED_FEATURE, message + " Use export for complete table data.");
    }
}
