package io.eagenerator;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.sqlite.SQLiteConnection;

import static io.eagenerator.CliFailure.Code.*;
import static io.eagenerator.ModelInput.JSON;

final class ProjectUpdate {
    record Edit(String target, String guid, String field, String before, String after) {
        String table() {
            return "element".equals(target) ? "t_object" : "t_diagram";
        }

        String column() {
            return "notes".equals(field) ? "note" : "name";
        }

        Edit inverse() {
            return new Edit(target, guid, field, after, before);
        }
    }

    record Patch(String baseRevision, List<Edit> edits) {}

    record Result(String beforeRevision, String afterRevision, boolean dryRun,
                  List<Edit> edits, Path backup, Patch undo) {}

    static Patch readPatch(Path path, boolean undo) throws IOException {
        try (var input = Files.newInputStream(path)) {
            JsonNode node = JSON.readTree(input);
            if (node == null) throw new CliFailure(INVALID_JSON, "Empty patch.");
            if (node.has("result")) node = node.get("result");
            String embedded = undo ? "undo" : "patch";
            if (node.has(embedded)) node = node.get(embedded);
            if (!node.isObject() || node.size() != 2 || !node.path("baseRevision").isTextual()
                    || !node.path("edits").isArray()) {
                throw new CliFailure(INVALID_MODEL, "A patch requires baseRevision and an edits array.");
            }
            for (JsonNode edit : node.get("edits")) {
                if (!edit.isObject() || edit.size() != 5 || !edit.has("before") || !edit.has("after")) {
                    throw new CliFailure(INVALID_MODEL, "Each edit requires target, guid, field, before and after.");
                }
            }
            return JSON.treeToValue(node, Patch.class);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new CliFailure(INVALID_MODEL, e.getOriginalMessage());
        }
    }

    static Result run(Path file, Patch patch, Path backup, boolean dryRun) throws IOException {
        if (RepositoryBackend.Format.forPath(file, true) == RepositoryBackend.Format.EAP) {
            throw new CliFailure(UNSUPPORTED_FEATURE, "Transactional update/rollback requires QEA or QEAX.");
        }
        validate(patch);
        SqliteRepository.requireHeader(file, INVALID_PROJECT);
        if (dryRun) {
            ProjectSnapshot snapshot = ProjectSnapshot.read(file);
            ProjectSnapshot expected = prepare(snapshot, patch);
            return new Result(snapshot.revision(), expected.revision(), true, patch.edits(), null, null);
        }

        if (backup == null) throw new CliFailure(USAGE, "An update requires --backup FILE.");
        backup = backup.toAbsolutePath().normalize();
        Path project = file.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(project)) throw new CliFailure(UNSUPPORTED_FEATURE, "Use the real project path.");
        if (Files.exists(backup, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw new CliFailure(OUTPUT_EXISTS, "Backup already exists: " + backup);
        }

        try (var connection = SqliteRepository.connect(project, "rw");
             var statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys=ON");
            statement.execute("BEGIN IMMEDIATE");
            boolean committed = false;
            try {
                ProjectSnapshot before = SqliteRepository.snapshot(connection);
                ProjectSnapshot expected = prepare(before, patch);
                for (Edit edit : patch.edits()) apply(connection, edit);
                ProjectSnapshot after = SqliteRepository.snapshot(connection);
                if (!expected.equals(after)) throw conflict("The database changed outside the requested fields.");
                try (var rows = statement.executeQuery("PRAGMA quick_check")) {
                    if (!rows.next() || !"ok".equals(rows.getString(1)) || rows.next()) {
                        throw new CliFailure(INVALID_PROJECT, "SQLite quick_check failed.");
                    }
                }
                saveBackup(project, backup, before);
                statement.execute("COMMIT");
                committed = true;
                return new Result(before.revision(), after.revision(), false, patch.edits(), backup,
                        new Patch(after.revision(), patch.edits().stream().map(Edit::inverse).toList()));
            } finally {
                if (!committed) statement.execute("ROLLBACK");
            }
        } catch (java.nio.file.FileAlreadyExistsException e) {
            throw new CliFailure(OUTPUT_EXISTS, "Backup already exists: " + backup);
        } catch (SQLException e) {
            throw new CliFailure(CONFLICT, "SQLite could not apply the update: " + e.getMessage());
        }
    }

    private static void validate(Patch patch) {
        if (patch.baseRevision() == null || !patch.baseRevision().matches("[0-9a-f]{64}")
                || patch.edits() == null || patch.edits().isEmpty()) {
            throw new CliFailure(INVALID_MODEL, "A patch needs an exported revision and at least one edit.");
        }
        Set<List<String>> keys = new HashSet<>();
        for (Edit edit : patch.edits()) {
            if (edit == null || edit.guid() == null || !edit.guid().matches(
                    "\\{[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\}")) {
                throw new CliFailure(INVALID_MODEL, "An edit requires a braced EA GUID.");
            }
            if (!"element".equals(edit.target()) && !"diagram".equals(edit.target())) {
                throw new CliFailure(UNSUPPORTED_FEATURE, "Patches support element and diagram targets.");
            }
            if ("name".equals(edit.field())) {
                ModelInput.requireName(edit.after(), "/edits/after");
            } else if (!"notes".equals(edit.field()) || !"element".equals(edit.target())) {
                throw new CliFailure(UNSUPPORTED_FEATURE, "Patches support names and element notes.");
            }
            if (!keys.add(List.of(edit.target(), edit.guid().toUpperCase(Locale.ROOT), edit.field()))) {
                throw conflict("A patch may edit a field only once.");
            }
        }
    }

    private static ProjectSnapshot prepare(ProjectSnapshot snapshot, Patch patch) {
        if (!snapshot.revision().equals(patch.baseRevision())) {
            throw conflict("Project revision changed. Export it again before applying a patch.");
        }
        Map<String, ProjectSnapshot.Table> tables = new LinkedHashMap<>(snapshot.tables());
        Map<String, List<JsonNode>> copies = new LinkedHashMap<>();
        for (Edit edit : patch.edits()) {
            List<JsonNode> rows = copies.computeIfAbsent(edit.table(), table -> new ArrayList<>(snapshot.rows(table)));
            int index = -1;
            for (int i = 0; i < rows.size(); i++) {
                if (!edit.guid().equalsIgnoreCase(rows.get(i).path("ea_guid").asText())) continue;
                if (index >= 0) throw conflict("Duplicate EA GUID: " + edit.guid());
                index = i;
            }
            if (index < 0) throw conflict("EA GUID missing: " + edit.guid());
            JsonNode row = rows.get(index);
            if ("Package".equalsIgnoreCase(row.path("object_type").asText())) {
                throw new CliFailure(UNSUPPORTED_FEATURE, "Package proxy elements cannot be updated independently.");
            }
            if (!row.has(edit.column())) throw new CliFailure(UNSUPPORTED_FEATURE, "Target field is unavailable.");
            if (!row.get(edit.column()).equals(ProjectSnapshot.scalar(edit.before()))) {
                throw conflict("Expected old value differs for " + edit.guid() + " " + edit.field());
            }
            var modified = (com.fasterxml.jackson.databind.node.ObjectNode) row.deepCopy();
            modified.set(edit.column(), ProjectSnapshot.scalar(edit.after()));
            rows.set(index, modified);
        }
        List<JsonNode> diagrams = copies.getOrDefault("t_diagram", List.of());
        for (Edit edit : patch.edits()) {
            if (!"diagram".equals(edit.target())) continue;
            JsonNode diagram = diagrams.stream().filter(row -> edit.guid().equalsIgnoreCase(row.path("ea_guid").asText()))
                    .findFirst().orElseThrow();
            if (diagrams.stream().anyMatch(row -> row != diagram && row.path("package_id").equals(diagram.path("package_id"))
                    && row.path("name").equals(diagram.path("name")))) {
                throw conflict("The package already has a diagram named " + edit.after());
            }
        }
        copies.forEach((table, rows) -> tables.put(table, new ProjectSnapshot.Table(tables.get(table).columns(), rows)));
        return new ProjectSnapshot(snapshot.format(), tables);
    }

    private static void apply(Connection connection, Edit edit) throws SQLException {
        String sql = "UPDATE " + edit.table() + " SET " + edit.column() + "=? WHERE ea_guid=? COLLATE NOCASE";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, edit.after());
            statement.setString(2, edit.guid());
            if (statement.executeUpdate() != 1) throw conflict("Unable to update exactly one row: " + edit.guid());
        }
    }

    static void saveBackup(Path project, Path backup, ProjectSnapshot before) throws IOException, SQLException {
        Path temporary = Files.createTempFile(backup.getParent(), ".ea-generator-backup-", ".tmp");
        try {
            try (Connection source = SqliteRepository.connect(project, "ro")) {
                int status = source.unwrap(SQLiteConnection.class).getDatabase().backup("main", temporary.toString(), null);
                if (status != 0) throw new IOException("SQLite backup failed (result " + status + ").");
            }
            if (!new SqliteRepository().snapshot(temporary).equals(before)) throw conflict("Backup revision differs.");
            RepositoryBackend.publish(temporary, backup);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static CliFailure conflict(String message) {
        return new CliFailure(CONFLICT, message);
    }
}
