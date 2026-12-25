package io.eagenerator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

import static io.eagenerator.ModelInput.JSON;
import static io.eagenerator.CliFailure.Code.*;

/** A conservative three-way preview: prior source IR, current native model, newly analyzed IR. */
final class SourceSync {
    static ObjectNode preview(Path project, SharedModel beforeSource, SharedModel afterSource) throws IOException {
        if (RepositoryBackend.Format.forPath(project, true) == RepositoryBackend.Format.EAP)
            throw new CliFailure(UNSUPPORTED_FEATURE, "Source sync preview requires QEA/QEAX; analyze and diff EAP or generate a new project.");
        if (!beforeSource.projectId().equals(afterSource.projectId())) throw conflict("Source projectId changed.");
        var snapshot = ProjectSnapshot.read(project);
        SharedModel current = SharedRepository.read(snapshot);
        ObjectNode before = JSON.valueToTree(beforeSource.stable()), after = JSON.valueToTree(afterSource.stable()), actual = JSON.valueToTree(current);
        // The native root GUID belongs to the template; the stable source package is the namespace anchor.
        String anchor = before.path("packages").path(0).path("id").asText();
        if (anchor.isBlank() || !index(actual.path("packages"), "id", "/packages").containsKey(anchor)) throw conflict("The prior source model does not identify this project.");
        ObjectNode merged = actual.deepCopy();
        for (String field : List.of("packages", "elements", "relationships", "diagrams")) {
            merged.set(field, mergeArray(before.path(field), actual.path(field), after.path(field), "id", "/" + field));
        }
        var desired = SharedModel.parse(merged);
        ObjectNode result = JSON.createObjectNode().put("dryRun", true).put("baseRevision", snapshot.revision());
        if (desired.equals(current)) return result.put("changed", false);
        var patch = JSON.<ObjectNode>valueToTree(new StructuralUpdate.Patch(2, snapshot.revision(), desired, false));
        var preview = StructuralUpdate.run(project, patch, null, true, false);
        result.put("changed", true).set("patch", patch);
        result.set("preview", JSON.valueToTree(preview));
        return result;
    }

    private static LinkedHashMap<String, JsonNode> index(JsonNode array, String key, String path) {
        var map = new LinkedHashMap<String, JsonNode>();
        for (JsonNode node : array) {
            String id = key == null ? node.asText() : node.path(key).asText();
            if (id.isBlank() || map.putIfAbsent(id, node) != null) throw conflict("Ambiguous identity in " + path);
        }
        return map;
    }
    private static ArrayNode mergeArray(JsonNode before, JsonNode actual, JsonNode after, String key, String path) {
        var old = index(before, key, path); var now = index(actual, key, path); var next = index(after, key, path);
        for (var entry : old.entrySet()) {
            String id = entry.getKey();
            if (!next.containsKey(id)) throw conflict("Source removal, move or rename requires explicit review: " + path + "/" + id);
            if (!now.containsKey(id)) throw conflict("Previously generated item missing in project: " + path + "/" + id);
        }
        ArrayNode result = JSON.createArrayNode();
        for (var entry : now.entrySet()) {
            String id = entry.getKey();
            if (!next.containsKey(id)) result.add(entry.getValue()); // manual content
            else if (!old.containsKey(id)) {
                if (!entry.getValue().equals(next.get(id))) throw conflict("New generated identity collides with an existing item: " + path + "/" + id);
                result.add(entry.getValue());
            } else if (key == null) result.add(entry.getValue());
            else result.add(mergeObject(old.get(id), entry.getValue(), next.get(id), path + "/" + id));
        }
        for (var entry : next.entrySet()) if (!now.containsKey(entry.getKey())) result.add(entry.getValue());
        return result;
    }

    private static JsonNode mergeObject(JsonNode before, JsonNode actual, JsonNode after, String path) {
        var fields = new LinkedHashSet<String>();
        before.fieldNames().forEachRemaining(fields::add); after.fieldNames().forEachRemaining(fields::add);
        var result = (ObjectNode) actual.deepCopy();
        for (String field : fields) {
            JsonNode a = before.path(field), b = actual.path(field), c = after.path(field);
            if (a.equals(c)) continue; // no source change; retain native/manual values
            String sub = path + "/" + field;
            if (Set.of("attributes", "operations", "parameters", "placements", "relationships").contains(field)) {
                String key = field.equals("placements") ? "element" : field.equals("relationships") ? null : "id";
                var array = mergeArray(a, b, c, key, sub);
                if (array.isEmpty() && !a.isArray() && !b.isArray()) result.remove(field);
                else result.set(field, array);
            } else if (equivalent(a, b) || equivalent(b, c)) {
                if (c.isMissingNode()) result.remove(field); else result.set(field, c);
            } else throw conflict("Source and manual values both changed: " + sub);
        }
        return result;
    }
    private static boolean equivalent(JsonNode a, JsonNode b) {
        return a.equals(b) || a.isMissingNode() && b.isNull() || b.isMissingNode() && a.isNull();
    }
    private static CliFailure conflict(String message) { return new CliFailure(CONFLICT, message); }
}
