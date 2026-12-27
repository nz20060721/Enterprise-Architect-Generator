package io.eagenerator;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.eagenerator.SharedModel.*;
import static io.eagenerator.UmlModel.*;

/** Projects native EA identities and occurrences without duplicating model definitions. */
final class SharedRepository {
    static SharedModel read(ProjectSnapshot snapshot) throws IOException {
        var reader = new RepositoryModel(snapshot);
        var packages = index(snapshot, "t_package", "package_id");
        var diagrams = index(snapshot, "t_diagram", "diagram_id");
        var allObjects = index(snapshot, "t_object", "object_id");
        var objects = new LinkedHashMap<>(allObjects);
        objects.values().removeIf(row -> "Package".equals(str(row, "object_type")));
        var connectors = index(snapshot, "t_connector", "connector_id");
        checkReferences(snapshot, packages, diagrams, allObjects, connectors);
        checkIdentities(snapshot, packages);
        var roots = packages.values().stream().filter(row -> num(row, "parent_id") == 0).toList();
        if (roots.size() != 1) throw unsupported("IR v2 requires one model root.");
        var root = roots.get(0);
        long rootId = num(root, "package_id");
        var definitions = new ArrayList<PackageDef>();
        for (var row : packages.values()) if (row != root) {
            long parent = num(row, "parent_id");
            definitions.add(new PackageDef(guid(row), str(row, "name"), parent == rootId ? null : guid(packages.get(parent))));
        }
        var kinds = new LinkedHashMap<Long, DiagramKind>();
        var views = new ArrayList<View>();
        var edgeKinds = new LinkedHashMap<Long, DiagramKind>();
        for (var d : diagrams.values()) {
            long diagramId = num(d, "diagram_id");
            var kind = DiagramKind.fromEaType(str(d, "diagram_type"));
            if (kind == null) throw unsupported("Unsupported EA diagram type.");
            var shown = new HashSet<Long>();
            var placements = new ArrayList<Placement>();
            for (var p : selected(snapshot, "t_diagramobjects", "diagram_id", diagramId, "sequence")) {
                long object = num(p, "object_id");
                if (!shown.add(object) || !objects.containsKey(object)) throw unsupported("Unsupported or repeated occurrence.");
                var bounds = LayoutReference.bounds(p);
                if (bounds == null) throw invalid("Invalid EA rectangle for object " + object);
                kinds.putIfAbsent(object, kind);
                String raw = str(p, "objectstyle");
                String style = raw == null ? null : raw.replaceAll("(?i)(?:^|(?<=;))DUID=[^;]*;?", "");
                placements.add(new Placement(guid(objects.get(object)),
                        new Layout(bounds.x(), bounds.y(), bounds.width(), bounds.height()), blank(style)));
            }
            var included = new HashSet<Long>();
            var hidden = new HashSet<Long>();
            for (var link : selected(snapshot, "t_diagramlinks", "diagramid", diagramId, "connectorid")) {
                long id = num(link, "connectorid");
                if (RepositoryModel.truth(link.path("hidden"))) hidden.add(id); else included.add(id);
            }
            var edges = new ArrayList<JsonNode>();
            for (var c : connectors.values()) {
                long id = num(c, "connector_id");
                if (hidden.contains(id)) continue;
                long owner = num(c, "diagramid");
                boolean both = shown.contains(num(c, "start_object_id")) && shown.contains(num(c, "end_object_id"));
                if (included.contains(id) || owner == diagramId || owner == 0 && both) {
                    if (!both) throw unsupported("Connector endpoint is missing from a diagram.");
                    edges.add(c);
                    edgeKinds.putIfAbsent(id, kind);
                }
            }
            edges.sort(Comparator.comparingLong(c -> num(c, kind == DiagramKind.SEQUENCE_DIAGRAM ? "seqno" : "connector_id")));
            views.add(new View(guid(d), guid(packages.get(num(d, "package_id"))), kind.id, str(d, "name"),
                    placements, edges.stream().map(SharedRepository::guid).toList()));
        }
        var nodes = new ArrayList<Definition>();
        for (var row : objects.values()) {
            long id = num(row, "object_id");
            var kind = kinds.get(id);
            if (kind == null) kind = java.util.Arrays.stream(DiagramKind.values()).filter(k -> k.elementKinds.stream()
                    .anyMatch(n -> NativeUml.node(k, n).name().equals(str(row, "object_type"))
                            && NativeUml.node(k, n).subtype() == num(row, "ntype"))).findFirst()
                    .orElseThrow(() -> unsupported("Unsupported unplaced EA element."));
            var element = reader.readElement(id, kind, connectors.values(), objects.keySet());
            var attrs = selected(snapshot, "t_attribute", "object_id", id, "pos").stream()
                    .map(SharedRepository::member).toList();
            var methods = selected(snapshot, "t_operation", "object_id", id, "pos").stream().map(op ->
                    new Method(guid(op), str(op, "name"), str(op, "type"), optional(
                            selected(snapshot, "t_operationparams", "operationid", num(op, "operationid"), "pos")
                                    .stream().map(SharedRepository::member).toList()))).toList();
            long parent = num(row, "parentid");
            nodes.add(new Definition(guid(row), guid(packages.get(num(row, "package_id"))), element.kind(),
                    element.name(), blank(element.notes()), optional(attrs), optional(methods),
                    parent == 0 ? null : guid(objects.get(parent)),
                    RepositoryModel.truth(row.path("abstract")) ? Boolean.TRUE : null));
        }
        var edges = new ArrayList<Edge>();
        for (var c : connectors.values()) {
            var kind = edgeKinds.get(num(c, "connector_id"));
            if (kind == null) kind = java.util.Arrays.stream(DiagramKind.values()).filter(k -> k.relationshipTypes.stream()
                    .anyMatch(n -> NativeUml.connector(n).equals(str(c, "connector_type")))).findFirst()
                    .orElseThrow(() -> unsupported("Unsupported connector."));
            var edge = reader.readEdge(c, objects.keySet(), kind);
            edges.add(new Edge(guid(c), edge.type(), edge.from(), edge.to(), edge.name(), edge.sourceMultiplicity(),
                    edge.targetMultiplicity(), edge.guard(), edge.event(), edge.effect()));
        }
        var model = new SharedModel(2, PROJECT, str(root, "name"), guid(root), definitions, nodes, edges, views);
        try {
            model.validate();
        } catch (CliFailure e) {
            throw unsupported("Project cannot be represented by IR v2: " + e.getMessage());
        }
        return model;
    }

    static boolean needsV2(ProjectSnapshot snapshot) {
        var seen = new HashSet<Long>();
        for (var row : snapshot.rows("t_diagramobjects")) if (!seen.add(num(row, "object_id"))) return true;
        var roots = snapshot.rows("t_package").stream().filter(row -> num(row, "parent_id") == 0)
                .map(row -> num(row, "package_id")).toList();
        return snapshot.rows("t_package").stream().anyMatch(row -> num(row, "parent_id") != 0
                && !roots.contains(num(row, "parent_id")))
                || snapshot.rows("t_object").stream().anyMatch(row -> !"Package".equals(str(row, "object_type"))
                && ("Enumeration".equals(str(row, "object_type")) || "record".equalsIgnoreCase(str(row, "stereotype"))
                || !seen.contains(num(row, "object_id")) || RepositoryModel.truth(row.path("abstract"))
                || num(row, "parentid") != 0 && !activityPartition(snapshot, num(row, "parentid"))));
    }

    private static boolean activityPartition(ProjectSnapshot snapshot, long id) {
        return snapshot.rows("t_object").stream().anyMatch(row -> num(row, "object_id") == id
                && "ActivityPartition".equals(str(row, "object_type")));
    }

    private static void checkIdentities(ProjectSnapshot snapshot, Map<Long, JsonNode> packages) {
        var ids = new HashSet<String>();
        var packageIds = new LinkedHashMap<String, JsonNode>();
        for (var row : packages.values()) packageIds.put(guid(row).toUpperCase(java.util.Locale.ROOT), row);
        var packageObjects = new HashSet<String>();
        for (String table : List.of("t_package", "t_object", "t_diagram", "t_connector", "t_attribute", "t_operation", "t_operationparams")) {
            for (var row : snapshot.rows(table)) {
                String id = guid(row).toUpperCase(java.util.Locale.ROOT);
                // EA stores a package and its browser object under the same GUID.
                if (table.equals("t_object") && "Package".equals(str(row, "object_type"))) {
                    var pkg = packageIds.get(id);
                    if (pkg == null || !packageObjects.add(id)
                            || !Long.toString(num(pkg, "package_id")).equals(str(row, "pdata1"))
                            || num(pkg, "parent_id") != num(row, "package_id")) {
                        throw invalid("Invalid package object " + id);
                    }
                } else if (!ids.add(id)) throw invalid("Duplicate GUID in " + table + ": " + id);
            }
        }
        var links = new HashSet<List<Long>>();
        for (var link : snapshot.rows("t_diagramlinks")) {
            if (!links.add(List.of(num(link, "diagramid"), num(link, "connectorid")))) throw invalid("Duplicate diagram link.");
        }
    }

    private static CliFailure invalid(String message) {
        return new CliFailure(CliFailure.Code.INVALID_PROJECT, message);
    }

    private static void checkReferences(ProjectSnapshot snapshot, Map<Long, JsonNode> packages, Map<Long, JsonNode> diagrams,
                                        Map<Long, JsonNode> objects, Map<Long, JsonNode> connectors) {
        var operations = index(snapshot, "t_operation", "operationid");
        index(snapshot, "t_attribute", "id");
        check(snapshot, "t_package", "parent_id", packages, true);
        check(snapshot, "t_object", "package_id", packages, false);
        check(snapshot, "t_object", "parentid", objects, true);
        check(snapshot, "t_diagram", "package_id", packages, false);
        check(snapshot, "t_diagramobjects", "diagram_id", diagrams, false);
        check(snapshot, "t_diagramobjects", "object_id", objects, false);
        check(snapshot, "t_connector", "start_object_id", objects, false);
        check(snapshot, "t_connector", "end_object_id", objects, false);
        check(snapshot, "t_connector", "diagramid", diagrams, true);
        check(snapshot, "t_diagramlinks", "diagramid", diagrams, false);
        check(snapshot, "t_diagramlinks", "connectorid", connectors, false);
        check(snapshot, "t_attribute", "object_id", objects, false);
        check(snapshot, "t_operation", "object_id", objects, false);
        check(snapshot, "t_operationparams", "operationid", operations, false);
        for (String table : List.of("t_attribute", "t_operation")) for (var row : snapshot.rows(table)) {
            String kind = str(objects.get(num(row, "object_id")), "object_type");
            if (kind == null || !Set.of("Class", "Interface", "Enumeration").contains(kind)) throw invalid("Invalid member owner in " + table);
        }
    }

    private static void check(ProjectSnapshot snapshot, String table, String column, Map<Long, JsonNode> target, boolean zeroAllowed) {
        for (JsonNode row : snapshot.rows(table)) {
            long id = num(row, column);
            if (zeroAllowed && id == 0 && row.path(column).isNull()) continue;
            if (!row.path(column).isIntegralNumber()) throw invalid("Invalid reference in " + table + "." + column);
            if (zeroAllowed && id == 0) continue;
            if (!target.containsKey(id)) throw new CliFailure(CliFailure.Code.INVALID_PROJECT,
                    "Missing native reference in " + table + "." + column + ": " + id);
        }
    }

    private static Map<Long, JsonNode> index(ProjectSnapshot snapshot, String table, String key) {
        var result = new LinkedHashMap<Long, JsonNode>();
        for (var row : snapshot.rows(table).stream().sorted(Comparator.comparingLong(r -> num(r, key))).toList()) {
            if (!row.path(key).isIntegralNumber() || num(row, key) <= 0 || result.putIfAbsent(num(row, key), row) != null) {
                throw invalid("Invalid or duplicate native ID: " + table + "." + key);
            }
        }
        return result;
    }

    private static List<JsonNode> selected(ProjectSnapshot snapshot, String table, String key, long value, String order) {
        return snapshot.rows(table).stream().filter(row -> num(row, key) == value)
                .sorted(Comparator.comparingLong(row -> num(row, order))).toList();
    }

    private static Member member(JsonNode row) { return new Member(guid(row), str(row, "name"), str(row, "type")); }
    private static <T> List<T> optional(List<T> list) { return list.isEmpty() ? null : list; }
    private static String blank(String value) { return value == null || value.isEmpty() ? null : value; }
    private static long num(JsonNode row, String key) { return row.path(key).asLong(); }
    private static String str(JsonNode row, String key) { return row.path(key).textValue(); }
    private static String guid(JsonNode row) {
        String value = row == null ? null : str(row, "ea_guid");
        if (value == null || value.isBlank()) throw invalid("Missing EA GUID.");
        if (!SharedModel.nativeGuid(value)) throw invalid("Invalid EA GUID: " + value);
        return value;
    }
    private static CliFailure unsupported(String message) {
        return new CliFailure(CliFailure.Code.UNSUPPORTED_FEATURE, message + " Use raw export for complete table data.");
    }
}
