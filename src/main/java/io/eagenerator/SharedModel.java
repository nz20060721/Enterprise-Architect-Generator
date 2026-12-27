package io.eagenerator;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;
import static io.eagenerator.ModelInput.JSON;
import static io.eagenerator.UmlModel.*;

/** IR v2: definitions form a single graph; diagram placements only reference it. */
record SharedModel(int irVersion, String kind, String model, String projectId,
                   List<PackageDef> packages, List<Definition> elements,
                   List<Edge> relationships, List<View> diagrams) {
    @JsonInclude(NON_NULL)
    record PackageDef(String id, String name, String parent) {}
    @JsonInclude(NON_NULL)
    record Member(String id, String name, String type) {}
    @JsonInclude(NON_NULL)
    record Method(String id, String name, String type, List<Member> parameters) {}
    @JsonInclude(NON_NULL)
    record Definition(String id, String packageId, String kind, String name, String notes,
                      List<Member> attributes, List<Method> operations, String parent, Boolean isAbstract) {
        Element in(Placement view, String lane) {
            return new Element(id, kind, name, notes,
                    attributes == null ? null : attributes.stream().map(a -> new Attribute(a.name, a.type)).toList(),
                    operations == null ? null : operations.stream().map(m -> new Operation(m.name, m.type,
                            m.parameters == null ? null : m.parameters.stream()
                                    .map(p -> new Parameter(p.name, p.type)).toList())).toList(),
                    lane, view == null ? null : view.layout);
        }
    }
    @JsonInclude(NON_NULL)
    record Edge(String id, String type, String from, String to, String name, String sourceMultiplicity,
                String targetMultiplicity, String guard, String event, String effect) {
        Relationship link() {
            return new Relationship(type, from, to, name, sourceMultiplicity, targetMultiplicity, guard, event, effect);
        }
    }
    @JsonInclude(NON_NULL)
    record Placement(String element, Layout layout, String style) {}
    record View(String id, String packageId, String kind, String name, List<Placement> placements,
                List<String> relationships) {}

    static SharedModel parse(ObjectNode input) throws JsonProcessingException {
        JsonNode sourceViews = input.path("diagrams");
        if (sourceViews.isArray()) for (int i = 0; i < sourceViews.size(); i++) {
            ModelInput.validateLayouts(sourceViews.get(i).path("placements"), "/diagrams/" + i + "/placements", true);
        }
        SharedModel result = ModelInput.bind(input, SharedModel.class, "");
        result.validate();
        result.stable().validate(); // Also reject a supplied GUID that collides with a derived GUID.
        return result;
    }

    void validate() throws JsonProcessingException {
        if (irVersion != 2 || !PROJECT.equals(kind)) fail("/kind", "IR v2 requires a project.");
        id(projectId, "/projectId");
        ModelInput.requireName(model, "/model");
        required(packages, "/packages");
        required(elements, "/elements");
        required(relationships, "/relationships");
        required(diagrams, "/diagrams");
        var unique = new HashSet<String>();
        var packageMap = new LinkedHashMap<String, PackageDef>();
        var nodes = new LinkedHashMap<String, Definition>();
        var edges = new LinkedHashMap<String, Edge>();
        var names = new HashSet<List<String>>();
        for (PackageDef p : packages) {
            add(unique, p.id, "/packages/id");
            ModelInput.requireName(p.name, "/packages/name");
            if (!names.add(List.of(p.parent == null ? "" : p.parent, p.name))) fail("/packages", "Duplicate sibling package name.");
            packageMap.put(p.id, p);
        }
        for (PackageDef p : packages) {
            checkAncestry(p.id, key -> {
                PackageDef node = packageMap.get(key);
                if (node == null) fail("/packages/parent", "Unknown package: " + key);
                return node.parent;
            }, "/packages/parent");
        }
        for (Definition d : elements) {
            add(unique, d.id, "/elements/id");
            if (!packageMap.containsKey(d.packageId)) fail("/elements/packageId", "Unknown element package.");
            ModelInput.requireName(d.name, "/elements/name");
            if (d.kind == null || kinds(d.kind).isEmpty()) fail("/elements/kind", "Unknown element kind.");
            if ((d.attributes != null || d.operations != null || d.isAbstract != null)
                    && !Set.of(CLASS, INTERFACE, "enumeration", "record").contains(d.kind)) fail("/elements", "Class members and abstraction require a classifier.");
            if (d.isAbstract != null && !CLASS.equals(d.kind)) fail("/elements/isAbstract", "Only a class can declare isAbstract.");
            if (d.attributes != null) for (Member a : required(d.attributes, "/elements/attributes")) member(unique, a);
            if (d.operations != null) for (Method m : required(d.operations, "/elements/operations")) {
                add(unique, m.id, "/elements/operations/id");
                ModelInput.requireName(m.name, "/elements/operations/name");
                ModelInput.requireName(m.type, "/elements/operations/type");
                if (m.parameters != null) for (Member a : required(m.parameters, "/elements/operations/parameters")) member(unique, a);
            }
            nodes.put(d.id, d);
        }
        for (Definition d : elements) {
            checkAncestry(d.id, key -> {
                Definition node = nodes.get(key);
                if (node == null) fail("/elements/parent", "Unknown parent: " + key);
                if (node.parent != null) {
                    Definition owner = nodes.get(node.parent);
                    if (owner == null || !owner.packageId.equals(node.packageId) || !container(owner.kind, node.kind)) {
                        fail("/elements/parent", "Invalid parent kind or package for " + key);
                    }
                }
                return node.parent;
            }, "/elements/parent");
        }
        for (Edge e : relationships) {
            add(unique, e.id, "/relationships/id");
            if (!nodes.containsKey(e.from) || !nodes.containsKey(e.to)) fail("/relationships", "Unknown relationship endpoint: " + e.id);
            if (e.type == null || java.util.Arrays.stream(DiagramKind.values()).noneMatch(k -> k.relationshipTypes.contains(e.type))) {
                fail("/relationships/type", "Unknown relationship kind.");
            }
            edges.put(e.id, e);
        }
        names.clear();
        Map<String, NativeUml.NodeType> nativeTypes = new HashMap<>();
        Map<String, Integer> edgeUses = new HashMap<>();
        for (View view : diagrams) {
            add(unique, view.id, "/diagrams/id");
            if (!packageMap.containsKey(view.packageId)) fail("/diagrams/packageId", "Unknown diagram package.");
            ModelInput.requireName(view.name, "/diagrams/name");
            if (!names.add(List.of(view.packageId, view.name))) fail("/diagrams/name", "Duplicate diagram name in a package.");
            DiagramKind kind = DiagramKind.fromId(view.kind);
            if (kind == null) fail("/diagrams/kind", "Unknown diagram kind.");
            var shown = new HashSet<String>();
            for (Placement p : required(view.placements, "/diagrams/placements")) {
                Definition d = nodes.get(p.element);
                if (d == null || !shown.add(p.element) || !kind.elementKinds.contains(d.kind)) {
                    fail("/diagrams/placements", "Missing, duplicate or incompatible placement: " + p.element);
                }
                if (p.style != null && (p.style.length() > 200 || p.style.toUpperCase(Locale.ROOT).contains("DUID=")
                        || p.style.codePoints().anyMatch(Character::isISOControl))) {
                    fail("/diagrams/placements/style", "Invalid EA object style (DUID is reserved).");
                }
                var nativeType = NativeUml.node(kind, d.kind);
                if (nativeTypes.putIfAbsent(d.id, nativeType) != null && !nativeTypes.get(d.id).equals(nativeType)) {
                    fail("/diagrams/placements", "A shared element cannot change its native EA type.");
                }
            }
            for (Placement p : view.placements) {
                Definition d = nodes.get(p.element);
                if (d.parent != null && !shown.contains(d.parent)) fail("/diagrams/placements", "A contained element requires its parent in the view.");
            }
            var used = new HashSet<String>();
            for (String e : required(view.relationships, "/diagrams/relationships")) {
                Edge edge = edges.get(e);
                if (edge == null || !used.add(e) || !shown.contains(edge.from) || !shown.contains(edge.to)) {
                    fail("/diagrams/relationships", "Missing, repeated or unplaced relationship: " + e);
                }
                edgeUses.merge(e, 1, Integer::sum);
            }
            Diagram expanded = expand(view, packageMap, nodes, edges);
            if (expanded.elements().isEmpty()) continue; // Empty views are legal in IR v2.
            ModelInput.readDiagram(JSON.valueToTree(expanded), "/diagrams/" + view.id, true);
        }
        for (Definition d : elements) {
            if (!nativeTypes.containsKey(d.id) && kinds(d.kind).stream().map(k -> NativeUml.node(k, d.kind)).distinct().count() != 1) {
                fail("/elements/kind", "Ambiguous native element type without a diagram: " + d.id);
            }
        }
        for (Edge e : relationships) {
            if (NativeUml.sequenceMessage(e.type) && edgeUses.getOrDefault(e.id, 0) != 1) {
                fail("/relationships", "A sequence message belongs to exactly one diagram.");
            }
            if (!edgeUses.containsKey(e.id)) {
                Definition from = nodes.get(e.from), to = nodes.get(e.to);
                var candidates = java.util.Arrays.stream(DiagramKind.values()).filter(k -> k.relationshipTypes.contains(e.type)
                        && k.elementKinds.contains(from.kind) && k.elementKinds.contains(to.kind)).toList();
                boolean valid = false;
                for (DiagramKind k : candidates) {
                    try {
                        ModelInput.validateDiagram(new Diagram(k.id, "Model", "Relationship", List.of(from.in(null, null), to.in(null, null)),
                                List.of(e.link())), k, Map.of(from.id, from.kind, to.id, to.kind),
                                JSON.valueToTree(List.of(e.link())), "/relationships");
                        valid = true;
                        break;
                    } catch (CliFailure | IllegalArgumentException ignored) { }
                }
                if (!valid) fail("/relationships", "Invalid unplaced relationship: " + e.id);
            }
        }
    }

    private static boolean container(String parent, String child) {
        return ("partition".equals(parent) && kinds(child).contains(DiagramKind.ACTIVITY_DIAGRAM) && !"partition".equals(child))
                || ("state".equals(parent) && Set.of("state", "initial", "final").contains(child))
                || ("boundary".equals(parent) && USE_CASE.equals(child))
                || (Set.of("node", "device", "executionEnvironment").contains(parent)
                        && Set.of("node", "device", "executionEnvironment", "artifact").contains(child))
                || (COMPONENT.equals(parent) && "port".equals(child));
    }

    private static List<DiagramKind> kinds(String kind) {
        return java.util.Arrays.stream(DiagramKind.values()).filter(k -> k.elementKinds.contains(kind)).toList();
    }

    NativeUml.NodeType nativeType(Definition definition) {
        for (View view : diagrams) if (view.placements.stream().anyMatch(p -> p.element.equals(definition.id))) {
            return NativeUml.node(DiagramKind.fromId(view.kind), definition.kind);
        }
        return NativeUml.node(kinds(definition.kind).get(0), definition.kind);
    }

    private static <T> List<T> required(List<T> value, String path) {
        if (value == null || value.stream().anyMatch(java.util.Objects::isNull)) fail(path, "Expected an array without null entries.");
        return value;
    }

    private static void member(Set<String> unique, Member m) {
        add(unique, m.id, "/elements/members/id");
        ModelInput.requireName(m.name, "/elements/members/name");
        ModelInput.requireName(m.type, "/elements/members/type");
    }

    private static void checkAncestry(String root, Function<String, String> parent, String path) {
        var seen = new HashSet<String>();
        for (String at = root; at != null; at = parent.apply(at)) {
            if (!seen.add(at)) fail(path, "Containment cycle at " + at);
        }
    }

    static void fail(String path, String message) { throw new CliFailure(CliFailure.Code.INVALID_MODEL, message, path); }

    private static void id(String id, String path) {
        if (id == null || id.isBlank() || !id.equals(id.strip()) || id.codePoints().anyMatch(Character::isISOControl)) {
            fail(path, "Expected a nonblank identifier.");
        }
    }

    private static void add(Set<String> ids, String id, String path) {
        id(id, path);
        if (!ids.add(id.toUpperCase(Locale.ROOT))) fail(path, "Duplicate global ID: " + id);
    }

    <T> Map<String, T> index(List<T> items, Function<T, String> id) {
        var result = new LinkedHashMap<String, T>();
        for (T item : items) result.put(id.apply(item), item);
        return result;
    }

    Diagram expand(View view) {
        return expand(view, index(packages, PackageDef::id), index(elements, Definition::id), index(relationships, Edge::id));
    }

    private static Diagram expand(View view, Map<String, PackageDef> packages, Map<String, Definition> nodes, Map<String, Edge> edges) {
        var elements = view.placements.stream().map(p -> {
            Definition d = nodes.get(p.element);
            String lane = d.parent != null && "partition".equals(nodes.get(d.parent).kind) ? d.parent : null;
            return d.in(p, lane);
        }).toList();
        return new Diagram(view.kind, packages.get(view.packageId).name, view.name, elements,
                view.relationships.stream().map(e -> edges.get(e).link()).toList());
    }

    UmlModel expand() {
        return new UmlModel(2, PROJECT, model, diagrams.stream().map(this::expand).toList(), this);
    }

    SharedModel inheritPlacements(SharedModel previous) {
        var views = previous.index(previous.diagrams, View::id);
        var inherited = diagrams.stream().map(view -> {
            View old = views.get(view.id);
            if (old == null) return view;
            var occurrences = previous.index(old.placements, Placement::element);
            return new View(view.id, view.packageId, view.kind, view.name, view.placements.stream().map(p -> {
                Placement saved = occurrences.get(p.element);
                if (saved == null) return p;
                Layout layout = p.layout;
                Layout prior = saved.layout;
                if (prior != null) {
                    layout = layout == null ? prior : new Layout(
                            layout.x() == null ? prior.x() : layout.x(), layout.y() == null ? prior.y() : layout.y(),
                            layout.width() == null ? prior.width() : layout.width(), layout.height() == null ? prior.height() : layout.height());
                }
                return new Placement(p.element, layout, p.style == null ? saved.style : p.style);
            }).toList(), view.relationships);
        }).toList();
        return new SharedModel(irVersion, kind, model, projectId, packages, elements, relationships, inherited);
    }

    static boolean nativeGuid(String value) {
        return value != null && value.matches("\\{[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}\\}");
    }

    private String guid(String id) {
        if (id == null) return null;
        if (nativeGuid(id)) {
            return id.toUpperCase(Locale.ROOT);
        }
        return "{" + UUID.nameUUIDFromBytes(("EA Generator IR2\0" + projectId + "\0" + id)
                .getBytes(StandardCharsets.UTF_8)).toString().toUpperCase(Locale.ROOT) + "}";
    }

    private Member stable(Member m) { return new Member(guid(m.id), m.name, m.type); }

    SharedModel stable() {
        return new SharedModel(2, PROJECT, model, projectId,
                packages.stream().map(p -> new PackageDef(guid(p.id), p.name, guid(p.parent))).toList(),
                elements.stream().map(d -> new Definition(guid(d.id), guid(d.packageId), d.kind, d.name, d.notes,
                        d.attributes == null ? null : d.attributes.stream().map(this::stable).toList(),
                        d.operations == null ? null : d.operations.stream().map(m -> new Method(guid(m.id), m.name, m.type,
                                m.parameters == null ? null : m.parameters.stream().map(this::stable).toList())).toList(),
                        guid(d.parent), d.isAbstract)).toList(),
                relationships.stream().map(e -> new Edge(guid(e.id), e.type, guid(e.from), guid(e.to), e.name,
                        e.sourceMultiplicity, e.targetMultiplicity, e.guard, e.event, e.effect)).toList(),
                diagrams.stream().map(v -> new View(guid(v.id), guid(v.packageId), v.kind, v.name,
                        v.placements.stream().map(p -> new Placement(guid(p.element), p.layout, p.style)).toList(),
                        v.relationships.stream().map(this::guid).toList())).toList());
    }
}
