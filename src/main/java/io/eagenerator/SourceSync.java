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
    private final ObjectNode review;
    private final ArrayNode issues = JSON.createArrayNode();
    private final Set<String> decisions = new HashSet<>();
    private boolean deletion;

    private SourceSync(JsonNode review, String revision) {
        if (review == null) {
            this.review = null;
            return;
        }
        if (!(review instanceof ObjectNode object) || !revision.equals(review.path("baseRevision").asText())) {
            throw conflict("Review must identify the current project revision.");
        }
        this.review = object;
        object.fieldNames().forEachRemaining(field -> {
            if (!Set.of("baseRevision", "renames", "decisions").contains(field)) throw conflict("Unknown review field: " + field);
        });
        for (String field : List.of("renames", "decisions")) {
            if (object.has(field) && !object.path(field).isObject()) throw conflict("Expected an object for " + field);
        }
        object.path("decisions").fieldNames().forEachRemaining(decisions::add);
    }

    static ObjectNode preview(Path project, SharedModel beforeSource, SharedModel afterSource, JsonNode review) throws IOException {
        if (!beforeSource.projectId().equals(afterSource.projectId())) throw conflict("Source projectId changed.");
        var snapshot = ProjectSnapshot.read(project);
        SharedModel current = SharedRepository.read(snapshot);
        ObjectNode before = JSON.valueToTree(beforeSource.stable()), after = JSON.valueToTree(afterSource.stable()), actual = JSON.valueToTree(current);
        // The native root GUID belongs to the template; the stable source package is the namespace anchor.
        String anchor = before.path("packages").path(0).path("id").asText();
        if (anchor.isBlank() || !index(actual.path("packages"), "id", "/packages").containsKey(anchor)) throw conflict("The prior source model does not identify this project.");
        var sync = new SourceSync(review, snapshot.revision());
        if (review != null) sync.rename(before, after);
        ObjectNode merged = actual.deepCopy();
        for (String field : List.of("packages", "elements", "relationships", "diagrams")) {
            merged.set(field, sync.mergeArray(before.path(field), actual.path(field), after.path(field), "id", "/" + field));
        }
        ObjectNode result = JSON.createObjectNode().put("dryRun", true).put("baseRevision", snapshot.revision());
        if (!sync.decisions.isEmpty()) throw conflict("Unused review decisions: " + sync.decisions);
        if (!sync.issues.isEmpty()) {
            result.put("reviewRequired", true).set("issues", sync.issues);
            return result;
        }
        var desired = SharedModel.parse(merged);
        if (review != null) {
            result.set("nextBaseline", after);
            if (review.has("renames")) result.set("renames", review.path("renames"));
        }
        if (desired.equals(current)) return result.put("changed", false);
        var patch = JSON.<ObjectNode>valueToTree(new StructuralUpdate.Patch(2, snapshot.revision(), desired, sync.deletion));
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

    private ArrayNode mergeArray(JsonNode before, JsonNode actual, JsonNode after, String key, String path) {
        var old = index(before, key, path); var now = index(actual, key, path); var next = index(after, key, path);
        for (var entry : old.entrySet()) {
            String id = entry.getKey();
            String item = path + "/" + id;
            if (!next.containsKey(id) || !now.containsKey(id)) {
                String choice = decide(item, entry.getValue(), now.get(id), next.get(id));
                if (choice.equals("source")) {
                    if (!next.containsKey(id)) {
                        deletion |= now.containsKey(id);
                        now.remove(id);
                    }
                } else if (now.containsKey(id)) next.put(id, now.get(id));
                else next.remove(id);
            }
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

    private JsonNode mergeObject(JsonNode before, JsonNode actual, JsonNode after, String path) {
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
            } else if (decide(sub, a, b, c).equals("source")) {
                if (c.isMissingNode()) result.remove(field); else result.set(field, c);
            }
        }
        return result;
    }

    private String decide(String path, JsonNode old, JsonNode actual, JsonNode next) {
        if (review == null) throw conflict("Source removal, identity change or concurrent edit requires review: " + path);
        String choice = review.path("decisions").path(path).asText();
        if (decisions.remove(path)) {
            if (!Set.of("source", "project").contains(choice)) throw conflict("Choose source or project at " + path);
            return choice;
        }
        var issue = issues.addObject().put("path", path);
        issue.set("baseline", old);
        issue.set("project", actual);
        issue.set("source", next);
        return "project";
    }

    private void rename(ObjectNode before, ObjectNode after) {
        var mapping = new HashMap<String, String>();
        var old = identities(before);
        var next = identities(after);
        review.path("renames").fields().forEachRemaining(entry -> {
            String from = entry.getKey(), to = entry.getValue().asText();
            if (!old.containsKey(from) || !old.get(from).equals(next.get(to)) || old.containsKey(to)
                    || next.containsKey(from) || mapping.put(to, from) != null) {
                throw conflict("Invalid or ambiguous reviewed identity: " + from);
            }
        });
        for (String field : List.of("packages", "elements", "relationships", "diagrams")) {
            for (var item : after.path(field)) {
                var object = (ObjectNode) item;
                for (String key : List.of("id", "parent", "packageId", "from", "to")) remap(object, key, mapping);
                for (var placement : item.path("placements")) remap((ObjectNode) placement, "element", mapping);
                for (String members : List.of("attributes", "operations")) for (var member : item.path(members)) {
                    remap((ObjectNode) member, "id", mapping);
                    for (var param : member.path("parameters")) remap((ObjectNode) param, "id", mapping);
                }
                if (item.path("relationships") instanceof ArrayNode links) {
                    for (int i = 0; i < links.size(); i++) {
                        String id = mapping.get(links.get(i).asText());
                        if (id != null) links.set(i, JSON.getNodeFactory().textNode(id));
                    }
                }
            }
        }
    }

    private static Map<String, String> identities(ObjectNode model) {
        var ids = new HashMap<String, String>();
        for (String field : List.of("packages", "elements", "relationships", "diagrams")) {
            for (var item : model.path(field)) {
                ids.put(item.path("id").asText(), field + ":" + item.path("kind").asText() + item.path("type").asText());
                for (String members : List.of("attributes", "operations")) for (var member : item.path(members)) {
                    ids.put(member.path("id").asText(), members);
                    for (var param : member.path("parameters")) ids.put(param.path("id").asText(), "parameter");
                }
            }
        }
        return ids;
    }

    private static void remap(ObjectNode item, String key, Map<String, String> mapping) {
        String id = mapping.get(item.path(key).asText());
        if (id != null) item.put(key, id);
    }

    private static boolean equivalent(JsonNode a, JsonNode b) {
        return a.equals(b) || a.isMissingNode() && b.isNull() || b.isMissingNode() && a.isNull();
    }
    private static CliFailure conflict(String message) { return new CliFailure(CONFLICT, message); }
}
