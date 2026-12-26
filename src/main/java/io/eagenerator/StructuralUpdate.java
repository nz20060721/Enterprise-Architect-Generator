package io.eagenerator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static io.eagenerator.CliFailure.Code.*;
import static io.eagenerator.ModelInput.JSON;

/** Structural edits use the generation mapper, retaining existing native IDs and columns. */
final class StructuralUpdate {
    static final List<String> ORDER = List.of("t_package", "t_object", "t_attribute", "t_operation",
            "t_operationparams", "t_diagram", "t_diagramobjects", "t_connector", "t_diagramlinks");
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");

    record Key(String table, String identity) {}
    record Change(String table, String identity, JsonNode before, JsonNode after) {
        Key key() { return new Key(table, identity); }
        Change inverse() { return new Change(table, identity, after, before); }
    }
    record Patch(int patchVersion, String baseRevision, SharedModel model, boolean allowDelete) {}
    record Undo(int patchVersion, String baseRevision, String restoredRevision, List<Change> rows) {}
    record Result(String beforeRevision, String afterRevision, boolean dryRun, List<Change> changes,
                  Path backup, Undo undo) {}

    static JsonNode read(Path path, boolean undo) throws IOException {
        try (var stream = Files.newInputStream(path)) {
            JsonNode node = JSON.readTree(stream);
            if (node != null && node.has("result")) node = node.get("result");
            if (node != null && node.has(undo ? "undo" : "patch")) node = node.get(undo ? "undo" : "patch");
            return node;
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw invalid(e.getOriginalMessage());
        }
    }

    static Result run(Path file, JsonNode input, Path backup, boolean dryRun, boolean undo) throws IOException {
        var format = RepositoryBackend.Format.forPath(file, true);
        if (input == null || !input.isObject() || input.path("patchVersion").asInt() != 2
                || !input.path("baseRevision").asText("").matches("[0-9a-f]{64}")) throw invalid("Invalid structural patch.");
        if (format == RepositoryBackend.Format.EAP) return JetUpdate.run(file, input, backup, dryRun, undo);
        SqliteRepository.requireHeader(file, INVALID_PROJECT);
        if (dryRun) {
            try (var connection = SqliteRepository.connect(file, "ro")) {
                connection.setAutoCommit(false);
                var before = SqliteRepository.snapshot(connection);
                var changes = plan(before, input, undo, true, highWater(connection));
                connection.commit();
                return new Result(before.revision(), null, true, changes, null, null);
            } catch (SQLException ex) {
                throw conflict("Unable to preview structural changes: " + ex.getMessage());
            }
        }
        if (backup == null) throw new CliFailure(USAGE, "A structural update requires --backup FILE.");
        Path project = file.toAbsolutePath().normalize();
        backup = backup.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(project)) throw invalid("Use the real project path.");
        if (Files.exists(backup, java.nio.file.LinkOption.NOFOLLOW_LINKS)) throw new CliFailure(OUTPUT_EXISTS, "Backup already exists.");
        try (var connection = SqliteRepository.connect(project, "rw"); var statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys=ON");
            statement.execute("BEGIN IMMEDIATE");
            boolean committed = false;
            try {
                var before = SqliteRepository.snapshot(connection);
                var changes = plan(before, input, undo, false, highWater(connection));
                apply(connection, changes);
                var after = SqliteRepository.snapshot(connection);
                var observed = verify(before, after, changes, undo);
                SharedRepository.read(after);
                if (undo && !after.revision().equals(input.path("restoredRevision").asText())) {
                    throw conflict("Rollback did not recover the recorded revision.");
                }
                try (var rows = statement.executeQuery("PRAGMA quick_check")) {
                    if (!rows.next() || !"ok".equals(rows.getString(1)) || rows.next()) throw conflict("SQLite quick_check failed.");
                }
                try (var rows = statement.executeQuery("PRAGMA foreign_key_check")) {
                    if (rows.next()) throw conflict("SQLite foreign_key_check failed.");
                }
                ProjectUpdate.saveBackup(project, backup, before);
                statement.execute("COMMIT");
                committed = true;
                return new Result(before.revision(), after.revision(), false, observed, backup,
                        new Undo(2, after.revision(), before.revision(), observed.stream().map(Change::inverse).toList()));
            } finally {
                if (!committed) statement.execute("ROLLBACK");
            }
        } catch (SQLException ex) {
            throw conflict("SQLite could not apply structural changes: " + ex.getMessage());
        }
    }

    private static Map<String, Long> highWater(Connection connection) throws SQLException {
        try (var statement = connection.createStatement();
             var tables = statement.executeQuery("SELECT 1 FROM sqlite_schema WHERE name='sqlite_sequence'")) {
            if (!tables.next()) return Map.of();
        }
        var ids = new HashMap<String, Long>();
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("SELECT name,seq FROM sqlite_sequence")) {
            while (rows.next()) ids.put(ProjectSnapshot.lower(rows.getString(1)), rows.getLong(2));
        }
        return ids;
    }

    static List<Change> plan(ProjectSnapshot snapshot, JsonNode input, boolean undo, boolean dryRun,
                                     Map<String, Long> highWater) throws IOException {
        if (!snapshot.revision().equals(input.path("baseRevision").asText())) throw conflict("Project revision changed.");
        var actual = actual(snapshot);
        if (undo) {
            if (input.size() != 4 || !input.path("rows").isArray() || !input.path("restoredRevision").asText("").matches("[0-9a-f]{64}")) {
                throw invalid("Invalid structural rollback receipt.");
            }
            var receipt = JSON.treeToValue(input, Undo.class);
            var seen = new java.util.HashSet<Key>();
            for (Change c : receipt.rows()) {
                if (c == null || !ORDER.contains(c.table()) || !seen.add(c.key())
                        || !Objects.equals(actual.get(c.key()), nullValue(c.before()))
                        || !validRow(snapshot, c, c.after()) || nullValue(c.before()) == null && nullValue(c.after()) == null) {
                    throw conflict("Rollback row differs or has an invalid identity.");
                }
            }
            guardDeletion(snapshot, receipt.rows());
            return receipt.rows();
        }
        if (input.size() != 4 || !input.path("allowDelete").isBoolean() || !input.path("model").isObject()) {
            throw invalid("Patch requires patchVersion, baseRevision, model and allowDelete.");
        }
        var old = SharedRepository.read(snapshot).stable();
        var desired = SharedModel.parse((ObjectNode) input.path("model")).stable().inheritPlacements(old);
        desired.validate();
        var previousPlan = new Planner(snapshot, actual, highWater);
        var nextPlan = new Planner(snapshot, actual, highWater);
        var reference = LayoutReference.read(snapshot);
        LocalDateTime now = LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        SharedModelWriter.write(previousPlan, old, reference, now);
        SharedModelWriter.write(nextPlan, desired, reference, now);
        var changes = new ArrayList<Change>();
        for (var entry : nextPlan.rows.entrySet()) {
            Key key = entry.getKey();
            ObjectNode next = entry.getValue();
            ObjectNode previous = previousPlan.rows.get(key);
            JsonNode current = actual.get(key);
            if (previous == null) {
                if (current != null) throw conflict("New identity collides with an existing EA row: " + key);
                changes.add(new Change(key.table(), key.identity(), null, next));
            } else {
                if (current == null) throw conflict("Expected EA identity missing: " + key);
                ObjectNode modified = current.deepCopy();
                var fields = new TreeSet<String>();
                previous.fieldNames().forEachRemaining(fields::add);
                next.fieldNames().forEachRemaining(fields::add);
                for (String field : fields) {
                    if (same(previous.get(field), next.get(field))) continue;
                    // Existing EA link styles contain client-specific routing and display settings.
                    // Changing a rectangle must not replace the retained connector's custom route.
                    if ("t_diagramlinks".equals(key.table()) && Set.of("style", "geometry").contains(field)) continue;
                    if (!current.has(field)) throw conflict("Target field unavailable: " + key + "/" + field);
                    if (unsafeIdentityChange(key.table(), field)) throw conflict("Changing a native type or relationship/member owner requires a new identity: " + key);
                    modified.set(field, next.has(field) ? next.get(field) : JSON.nullNode());
                }
                if (!current.equals(modified)) changes.add(new Change(key.table(), key.identity(), current, modified));
            }
        }
        for (var entry : previousPlan.rows.entrySet()) if (!nextPlan.rows.containsKey(entry.getKey())) {
            Key key = entry.getKey();
            JsonNode row = actual.get(key);
            if (row == null) throw conflict("Expected row missing: " + key);
            changes.add(new Change(key.table(), key.identity(), row, null));
        }
        if (changes.stream().anyMatch(c -> c.after() == null)) {
            if (!dryRun && !input.path("allowDelete").asBoolean()) throw conflict("Deletion requires explicit allowDelete=true.");
            guardDeletion(snapshot, changes);
        }
        if (changes.isEmpty()) throw invalid("No structural changes.");
        return changes;
    }

    private static boolean unsafeIdentityChange(String table, String column) {
        return switch (table) {
            case "t_object" -> Set.of("object_type", "ntype").contains(column);
            case "t_diagram" -> "diagram_type".equals(column);
            case "t_connector" -> Set.of("connector_type", "start_object_id", "end_object_id").contains(column);
            case "t_attribute", "t_operation" -> "object_id".equals(column);
            case "t_operationparams" -> "operationid".equals(column);
            default -> false;
        };
    }

    private static boolean validRow(ProjectSnapshot snapshot, Change change, JsonNode value) {
        if (nullValue(value) == null) return true;
        var table = snapshot.tables().get(change.table());
        return table != null && value.isObject() && key(change.table(), value).equals(change.key())
                && value.size() == table.columns().size() && table.columns().stream().allMatch(c -> value.has(c.name()));
    }

    static JsonNode nullValue(JsonNode value) { return value == null || value.isNull() ? null : value; }

    // Reject removals where references may exist outside the represented subset, including EA extension tables.
    private static void guardDeletion(ProjectSnapshot snapshot, List<Change> changes) {
        var removed = changes.stream().filter(c -> nullValue(c.after()) == null).map(Change::key).collect(Collectors.toSet());
        for (Change c : changes) {
            if (nullValue(c.after()) != null || !List.of("t_object", "t_connector", "t_package", "t_diagram", "t_operation",
                    "t_attribute", "t_operationparams").contains(c.table())) continue;
            String guid = c.before().path("ea_guid").asText("");
            String idColumn = switch (c.table()) {
                case "t_object" -> "object_id";
                case "t_package" -> "package_id";
                case "t_diagram" -> "diagram_id";
                case "t_connector" -> "connector_id";
                case "t_operation" -> "operationid";
                default -> "id";
            };
            long id = c.before().path(idColumn).asLong(-1);
            for (var table : snapshot.tables().entrySet()) for (JsonNode row : table.getValue().rows()) {
                if (ORDER.contains(table.getKey())) {
                    Key key = key(table.getKey(), row);
                    if (removed.contains(key)) continue;
                    var changed = changes.stream().filter(m -> m.key().equals(key)).findFirst();
                    if (changed.isPresent()) row = changed.get().after();
                }
                if (!guid.isEmpty() && row.toString().toUpperCase(java.util.Locale.ROOT).contains(guid.toUpperCase(java.util.Locale.ROOT))) {
                    throw conflict("Deletion may invalidate a reference in " + table.getKey());
                }
                if (id <= 0) continue;
                var fields = row.fields();
                while (fields.hasNext()) {
                    var field = fields.next();
                    String name = field.getKey().replace("_", "").toLowerCase(java.util.Locale.ROOT);
                    boolean ref = switch (c.table()) {
                        case "t_object" -> name.contains("objectid") || name.equals("elementid") || name.equals("classifier")
                                || name.equals("parentid") && !table.getKey().equals("t_package");
                        case "t_package" -> name.contains("packageid") || name.equals("parentid") && table.getKey().equals("t_package");
                        case "t_connector" -> name.contains("connectorid");
                        case "t_diagram" -> name.contains("diagramid");
                        case "t_operation" -> name.contains("operationid");
                        case "t_attribute" -> name.contains("attributeid") || table.getKey().equals("t_attributetag") && name.equals("elementid");
                        default -> false;
                    };
                    if (ref && field.getValue().asLong(-1) == id) throw conflict("Deletion may invalidate " + table.getKey() + "." + field.getKey());
                }
            }
        }
    }

    private static Map<Key, JsonNode> actual(ProjectSnapshot snapshot) {
        var result = new LinkedHashMap<Key, JsonNode>();
        for (String table : ORDER) for (JsonNode row : snapshot.rows(table)) {
            Key key = key(table, row);
            if (result.putIfAbsent(key, row) != null) throw conflict("Ambiguous native identity: " + key);
        }
        return result;
    }

    static Key key(String table, JsonNode row) {
        String identity = switch (table) {
            case "t_diagramobjects" -> row.path("diagram_id").asText() + "/" + row.path("object_id").asText();
            case "t_diagramlinks" -> row.path("diagramid").asText() + "/" + row.path("connectorid").asText();
            default -> row.path("ea_guid").asText("").toUpperCase(java.util.Locale.ROOT);
        };
        if (identity.isBlank()) throw conflict("Missing native identity in " + table);
        return new Key(table, identity);
    }

    private static final class Planner implements EaModelWriter.Tables {
        private final Map<Key, JsonNode> actual;
        private final ProjectSnapshot snapshot;
        private final Map<String, Long> highWater;
        private final Map<String, Integer> nextIds = new HashMap<>();
        final Map<Key, ObjectNode> rows = new LinkedHashMap<>();
        Planner(ProjectSnapshot snapshot, Map<Key, JsonNode> actual, Map<String, Long> highWater) {
            this.snapshot = snapshot;
            this.actual = actual;
            this.highWater = highWater;
        }
        @Override public int updateRoot(String name, LocalDateTime now) {
            var root = snapshot.rows("t_package").stream().filter(r -> r.path("parent_id").asLong() == 0).findFirst().orElseThrow();
            rows.put(key("t_package", root), JSON.createObjectNode().put("ea_guid", root.path("ea_guid").asText()).put("name", name));
            return root.path("package_id").asInt();
        }
        @Override public String occurrenceUid(int diagramId, int objectId, String proposed) {
            var row = actual.get(new Key("t_diagramobjects", diagramId + "/" + objectId));
            if (row == null) return proposed;
            var matcher = java.util.regex.Pattern.compile("(?i)(?:^|;)DUID=([^;]+)").matcher(row.path("objectstyle").asText(""));
            if (!matcher.find()) throw conflict("Existing diagram occurrence has no DUID.");
            return matcher.group(1);
        }
        @Override public int insert(String table, String idColumn, Map<String, Object> fields) {
            var row = JSON.createObjectNode();
            fields.forEach((column, value) -> row.set(ProjectSnapshot.lower(column), value instanceof LocalDateTime date
                    && !snapshot.format().equals("jet4")
                    ? JSON.getNodeFactory().textNode(TIMESTAMP.format(date)) : ProjectSnapshot.scalar(value)));
            Key key = key(table, row);
            JsonNode previous = actual.get(key);
            int id = 0;
            if (idColumn != null) {
                String column = ProjectSnapshot.lower(idColumn);
                id = previous != null ? previous.path(column).asInt() : nextIds.compute(table, (t, n) -> {
                    long previousId = n != null ? n : Math.max(highWater.getOrDefault(table, 0L),
                            snapshot.rows(table).stream().mapToLong(r -> r.path(column).asLong()).max().orElse(0));
                    if (previousId >= Integer.MAX_VALUE) throw conflict("No available native IDs in " + table);
                    return (int) previousId + 1;
                });
                row.put(column, id);
            }
            if (rows.putIfAbsent(key, row) != null) throw conflict("Repeated planned row: " + key);
            return id;
        }
    }

    private static void apply(Connection connection, List<Change> changes) throws SQLException {
        for (String table : ORDER) for (Change c : changes) if (table.equals(c.table()) && nullValue(c.before()) == null) mutate(connection, c);
        for (String table : ORDER) for (Change c : changes) if (table.equals(c.table())
                && nullValue(c.before()) != null && nullValue(c.after()) != null) mutate(connection, c);
        for (int i = ORDER.size() - 1; i >= 0; i--) for (Change c : changes) if (ORDER.get(i).equals(c.table())
                && nullValue(c.after()) == null) mutate(connection, c);
    }

    private static void mutate(Connection connection, Change change) throws SQLException {
        JsonNode before = nullValue(change.before()), after = nullValue(change.after());
        var fields = new ArrayList<String>();
        if (after != null) after.fieldNames().forEachRemaining(column -> {
            if (before == null || !same(before.get(column), after.get(column))) fields.add(column);
        });
        List<String> keys = switch (change.table()) {
            case "t_diagramobjects" -> List.of("diagram_id", "object_id");
            case "t_diagramlinks" -> List.of("diagramid", "connectorid");
            default -> List.of("ea_guid");
        };
        String table = quote(change.table());
        String where = keys.stream().map(k -> quote(k) + " IS ?").collect(Collectors.joining(" AND "));
        String sql = before == null ? "INSERT INTO " + table + " (" + fields.stream().map(StructuralUpdate::quote).collect(Collectors.joining(","))
                + ") VALUES (" + String.join(",", java.util.Collections.nCopies(fields.size(), "?")) + ")"
                : after == null ? "DELETE FROM " + table + " WHERE " + where
                : "UPDATE " + table + " SET " + fields.stream().map(k -> quote(k) + "=?").collect(Collectors.joining(",")) + " WHERE " + where;
        if (after != null && fields.isEmpty()) return;
        try (var statement = connection.prepareStatement(sql)) {
            int index = 1;
            if (after != null) for (String field : fields) statement.setObject(index++, value(after.get(field)));
            if (before != null) for (String field : keys) statement.setObject(index++, value(before.get(field)));
            if (statement.executeUpdate() != 1) throw conflict("Expected exactly one modified row: " + change.key());
        }
    }

    static List<Change> verify(ProjectSnapshot before, ProjectSnapshot after, List<Change> changes, boolean undo) {
        var expected = actual(before);
        var observed = actual(after);
        var result = new ArrayList<Change>();
        for (Change c : changes) {
            JsonNode next = nullValue(c.after()), row = observed.get(c.key());
            if (next == null) {
                if (row != null) throw conflict("Deletion did not persist.");
                expected.remove(c.key());
            } else {
                if (row == null) throw conflict("Missing written row.");
                if (undo || nullValue(c.before()) != null) {
                    if (!sameRow(next, row)) throw conflict("Written row differs: " + c.key());
                } else {
                    var fields = next.fields();
                    while (fields.hasNext()) {
                        var field = fields.next();
                        if (!same(field.getValue(), row.get(field.getKey()))) throw conflict("Inserted field differs: " + c.key() + "/" + field.getKey());
                    }
                }
                expected.put(c.key(), row);
            }
            result.add(new Change(c.table(), c.identity(), nullValue(c.before()), row));
        }
        if (!expected.equals(observed) || !before.tables().keySet().equals(after.tables().keySet())) throw conflict("Unexpected model row changes.");
        for (String table : before.tables().keySet()) {
            if (!before.tables().get(table).columns().equals(after.tables().get(table).columns())
                    || !ORDER.contains(table) && !before.tables().get(table).equals(after.tables().get(table))) {
                throw conflict("Unexpected changes outside model rows: " + table);
            }
        }
        return result;
    }

    static boolean sameRow(JsonNode a, JsonNode b) {
        if (a.size() != b.size()) return false;
        var fields = a.fields();
        while (fields.hasNext()) {
            var entry = fields.next();
            if (!same(entry.getValue(), b.get(entry.getKey()))) return false;
        }
        return true;
    }

    static boolean same(JsonNode a, JsonNode b) {
        if (Objects.equals(a, b)) return true;
        if (a == null || b == null) return false;
        if (a.isNumber() && b.isNumber()) return a.decimalValue().compareTo(b.decimalValue()) == 0;
        return a.isBoolean() && b.isIntegralNumber() && b.asInt() == (a.asBoolean() ? 1 : 0)
                || b.isBoolean() && a.isIntegralNumber() && a.asInt() == (b.asBoolean() ? 1 : 0);
    }

    static Object value(JsonNode node) {
        if (node == null || node.isNull()) return null;
        if (node.isTextual()) return node.asText();
        if (node.isBoolean()) return node.asBoolean();
        if (node.isNumber()) return node.numberValue();
        if (node.has("$date")) return LocalDateTime.parse(node.path("$date").asText());
        if (node.has("$base64")) return java.util.Base64.getDecoder().decode(node.path("$base64").asText());
        throw invalid("Unsupported SQLite scalar.");
    }
    private static String quote(String value) { return "\"" + value.replace("\"", "\"\"") + "\""; }
    static CliFailure conflict(String message) { return new CliFailure(CONFLICT, message); }
    private static CliFailure invalid(String message) { return new CliFailure(INVALID_MODEL, message); }
}
