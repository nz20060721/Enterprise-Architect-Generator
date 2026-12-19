package io.eagenerator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import static io.eagenerator.ModelInput.JSON;
import static io.eagenerator.UmlModel.*;

final class ModelDiff {
    private record Input(ProjectSnapshot snapshot, UmlModel model) {}

    static ObjectNode compare(Path before, Path after) throws IOException {
        Input left = open(before);
        Input right = open(after);
        if (left.snapshot != null && right.snapshot != null) return ProjectSnapshot.diff(left.snapshot, right.snapshot);
        if (left.model != null && left.model.shared() != null || right.model != null && right.model.shared() != null) {
            return shared(left, right);
        }
        UmlModel old = left.model != null ? left.model : RepositoryModel.project(left.snapshot);
        UmlModel next = right.model != null ? right.model : RepositoryModel.project(right.snapshot);
        Map<List<String>, String> leftGuids = left.snapshot == null && right.snapshot != null
                ? RepositoryModel.diagramGuids(right.snapshot) : Map.of();
        Map<List<String>, String> rightGuids = right.snapshot == null && left.snapshot != null
                ? RepositoryModel.diagramGuids(left.snapshot) : Map.of();
        var result = JSON.createObjectNode().put("comparison", "ir");
        ArrayNode changes = result.putArray("changes");
        Map<String, JsonNode> previous = facts(old, leftGuids, next);
        Map<String, JsonNode> desired = facts(next, rightGuids, old);
        var keys = new TreeSet<>(previous.keySet());
        keys.addAll(desired.keySet());
        for (String key : keys) {
            JsonNode a = previous.getOrDefault(key, JSON.nullNode());
            JsonNode b = desired.getOrDefault(key, JSON.nullNode());
            if (a.equals(b)) continue;
            var change = changes.addObject().put("key", key)
                    .put("kind", a.isNull() ? "add" : b.isNull() ? "remove" : "modify");
            change.set("before", a);
            change.set("after", b);
        }
        if (left.snapshot != null && right.model != null && "sqlite".equals(left.snapshot.format()) && !changes.isEmpty()) {
            var patch = patch(left.snapshot, changes);
            if (patch != null) result.set("patch", JSON.valueToTree(patch));
        }
        return result.put("equal", changes.isEmpty());
    }

    private static ObjectNode shared(Input left, Input right) throws IOException {
        SharedModel old = left.snapshot != null ? SharedRepository.read(left.snapshot) : left.model.shared();
        SharedModel next = right.snapshot != null ? SharedRepository.read(right.snapshot) : right.model.shared();
        if (old == null || next == null) throw new CliFailure(CliFailure.Code.UNSUPPORTED_FEATURE, "Compare two IR v2 models or an IR v2 model and project.");
        old = old.stable();
        next = next.stable();
        if (left.snapshot != null) next = next.inheritPlacements(old);
        var previous = sharedFacts(old);
        var desired = sharedFacts(next);
        var result = JSON.createObjectNode().put("comparison", "ir-v2");
        var changes = result.putArray("changes");
        var keys = new TreeSet<>(previous.keySet());
        keys.addAll(desired.keySet());
        for (String key : keys) {
            JsonNode a = previous.getOrDefault(key, JSON.nullNode()), b = desired.getOrDefault(key, JSON.nullNode());
            if (a.equals(b)) continue;
            var change = changes.addObject().put("key", key).put("kind", a.isNull() ? "add" : b.isNull() ? "remove" : "modify");
            change.set("before", a);
            change.set("after", b);
        }
        if (left.snapshot != null && "sqlite".equals(left.snapshot.format()) && !changes.isEmpty()) {
            result.set("patch", JSON.valueToTree(new StructuralUpdate.Patch(2, left.snapshot.revision(), next, false)));
        }
        return result.put("equal", changes.isEmpty());
    }

    private static Map<String, JsonNode> sharedFacts(SharedModel model) {
        var facts = new TreeMap<String, JsonNode>();
        facts.put("/model", JSON.valueToTree(model.model()));
        for (var p : model.packages()) facts.put("/packages/" + escape(p.id()), JSON.valueToTree(p));
        for (var p : model.elements()) facts.put("/elements/" + escape(p.id()), JSON.valueToTree(p));
        for (var p : model.relationships()) facts.put("/relationships/" + escape(p.id()), JSON.valueToTree(p));
        for (var p : model.diagrams()) facts.put("/diagrams/" + escape(p.id()), JSON.valueToTree(p));
        return facts;
    }

    private static ProjectUpdate.Patch patch(ProjectSnapshot snapshot, ArrayNode changes) {
        List<ProjectUpdate.Edit> edits = new java.util.ArrayList<>();
        for (JsonNode change : changes) {
            JsonNode old = change.path("before");
            JsonNode next = change.path("after");
            if (!old.isObject() || !next.isObject() || !old.path("id").isTextual()
                    || !old.path("id").equals(next.path("id"))) return null;
            ObjectNode previous = old.deepCopy();
            ObjectNode desired = next.deepCopy();
            previous.remove(List.of("name", "notes"));
            desired.remove(List.of("name", "notes"));
            if (!previous.equals(desired)) return null;
            for (String field : List.of("name", "notes")) {
                if (!old.path(field).equals(next.path(field))) {
                    edits.add(new ProjectUpdate.Edit("element", old.path("id").asText(), field,
                            old.path(field).textValue(), next.path(field).textValue()));
                }
            }
        }
        return edits.isEmpty() ? null : new ProjectUpdate.Patch(snapshot.revision(), edits);
    }

    private static Input open(Path path) throws IOException {
        if (!path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".json")) {
            return new Input(ProjectSnapshot.read(path), null);
        }
        try (var stream = Files.newInputStream(path)) {
            JsonNode value = JSON.readTree(stream);
            if (value != null && value.has("result")) value = value.get("result");
            if (value != null && value.has("snapshot")) value = value.get("snapshot");
            if (value != null && value.path("model").isObject()) value = value.get("model");
            if (value != null && value.has("snapshotVersion")) {
                if (value.path("snapshotVersion").asInt() != 1 || !value.path("tables").isObject()) {
                    throw new CliFailure(CliFailure.Code.INVALID_MODEL, "Unsupported snapshot JSON.");
                }
                var snapshot = JSON.treeToValue(value, ProjectSnapshot.class);
                return new Input(new ProjectSnapshot(snapshot.format(), snapshot.tables()), null);
            }
            return new Input(null, ModelInput.parse(value).model());
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new CliFailure(CliFailure.Code.INVALID_MODEL, e.getOriginalMessage());
        }
    }

    private static Map<String, JsonNode> facts(UmlModel model, Map<List<String>, String> guids, UmlModel other) {
        Map<String, JsonNode> result = new TreeMap<>();
        result.put("/model", JSON.getNodeFactory().textNode(model.model()));
        var otherElements = new HashMap<List<String>, java.util.Set<String>>();
        for (Diagram diagram : other.diagrams()) {
            otherElements.put(List.of(diagram.packageName(), diagram.diagram()),
                    diagram.elements().stream().map(Element::id).collect(java.util.stream.Collectors.toSet()));
        }
        for (Diagram diagram : model.diagrams()) {
            List<String> key = List.of(diagram.packageName(), diagram.diagram());
            String prefix = "/diagrams/" + escape(key.get(0)) + "/" + escape(key.get(1));
            result.put(prefix + "/kind", JSON.getNodeFactory().textNode(diagram.kind()));
            String guid = guids.get(key);
            var existingIds = otherElements.getOrDefault(key, java.util.Set.of());
            Map<String, String> ids = new HashMap<>();
            for (Element element : diagram.elements()) {
                ids.put(element.id(), guid == null || existingIds.contains(element.id())
                        ? element.id() : EaModelWriter.elementGuid(guid, element.id()));
            }
            for (Element element : diagram.elements()) {
                String id = ids.get(element.id());
                var value = JSON.<ObjectNode>valueToTree(element);
                value.put("id", id);
                value.remove("layout"); // Portable model diffs compare UML. Raw project diffs compare geometry.
                if (element.lane() != null) value.put("lane", ids.get(element.lane()));
                if (value.path("attributes").isEmpty()) value.remove("attributes");
                if (value.path("operations").isEmpty()) value.remove("operations");
                for (JsonNode operation : value.path("operations")) {
                    if (operation.path("parameters").isEmpty()) ((ObjectNode) operation).remove("parameters");
                }
                result.put(prefix + "/elements/" + escape(id), value);
            }
            List<ObjectNode> relationships = diagram.relationships().stream().map(link -> {
                var value = JSON.<ObjectNode>valueToTree(link);
                value.put("from", ids.get(link.from())).put("to", ids.get(link.to()));
                return value;
            }).toList();
            if (!"sequence".equals(diagram.kind())) {
                relationships = relationships.stream().sorted(Comparator.comparing(JsonNode::toString)).toList();
            }
            result.put(prefix + "/relationships", JSON.valueToTree(relationships));
        }
        return result;
    }

    private static String escape(String text) {
        return text.replace("~", "~0").replace("/", "~1");
    }
}
