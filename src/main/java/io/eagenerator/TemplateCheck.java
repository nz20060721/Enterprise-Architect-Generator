package io.eagenerator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static io.eagenerator.CliFailure.Code.INVALID_TEMPLATE;
import static io.eagenerator.RepositoryBackend.*;

/** Required native keys and column families. Extra EA tables and columns are preserved. */
final class TemplateCheck {
    private record Columns(String integers, String text) {}

    private static final Map<String, Columns> REQUIRED = Map.of(
            "t_package", new Columns("package_id parent_id", "name ea_guid"),
            "t_object", new Columns("object_id package_id parentid ntype", "name object_type ea_guid note"),
            "t_diagram", new Columns("diagram_id package_id", "name diagram_type ea_guid"),
            "t_diagramobjects", new Columns("diagram_id object_id sequence recttop rectleft rectright rectbottom", "objectstyle"),
            "t_connector", new Columns("connector_id start_object_id end_object_id diagramid", "connector_type ea_guid"),
            "t_diagramlinks", new Columns("diagramid connectorid", "geometry style"),
            "t_attribute", new Columns("id object_id pos", "name type ea_guid"),
            "t_operation", new Columns("operationid object_id pos", "name type ea_guid"),
            "t_operationparams", new Columns("operationid pos", "name type ea_guid"));

    static void before(RepositoryBackend backend, UmlModel model, Path template) throws IOException {
        if (!Files.isReadable(template)) throw invalid("Cannot read template: " + template);
        String name = template.getFileName().toString().toLowerCase(Locale.ROOT);
        boolean jet = backend instanceof EapGenerator;
        if (name.matches(".*\\.(eapx?|qeax?)") && Format.forPath(template, true).backend.equals("jet4") != jet) {
            throw invalid("Template extension and output database family differ.");
        }
        boolean members = model.diagrams().stream().flatMap(d -> d.elements().stream())
                .anyMatch(e -> e.attributes() != null || e.operations() != null);
        if (model.shared() != null) {
            members |= model.shared().elements().stream().anyMatch(e -> e.attributes() != null || e.operations() != null);
        }
        try {
            if (jet) jet(template, members);
            else sqlite(template, members);
        } catch (CliFailure ex) {
            throw ex;
        } catch (SQLException | IOException | RuntimeException ex) {
            throw invalid("Cannot preflight the template: " + ex.getMessage());
        }
    }

    private static void jet(Path template, boolean members) throws IOException {
        try (var db = EapGenerator.open(EapGenerator.database(template).setReadOnly(true), INVALID_TEMPLATE)) {
            if (!EapGenerator.JET4.contains(db.getFileFormat())) throw invalid("Expected Jet 4.0, found " + db.getFileFormat());
            for (var entry : REQUIRED.entrySet()) {
                String table = entry.getKey();
                var data = db.getTable(table);
                if (data == null && optional(table, members)) continue;
                if (data == null) throw invalid("Missing template table: " + table);
                var columns = new HashMap<String, String>();
                data.getColumns().forEach(c -> columns.put(ProjectSnapshot.lower(c.getName()), c.getType().name()));
                check(table, entry.getValue(), columns, true);
                int expectedRows = table.equals("t_package") ? 1 : 0;
                int count = 0;
                for (var row : data) {
                    if (++count > expectedRows) throw invalid("Expected a blank Jet table: " + table);
                }
                if (count != expectedRows || data.getRowCount() != expectedRows) {
                    throw invalid("Unexpected row count in Jet table: " + table);
                }
                if (table.equals("t_package")) {
                    var root = data.iterator().next();
                    if (!SharedModel.nativeGuid(root.getString("ea_guid")) || !Integer.valueOf(0).equals(root.getInt("Parent_ID")) || root.getInt("Package_ID") == null
                            || root.getInt("Package_ID") <= 0) throw invalid("Invalid Jet root package.");
                }
            }
        }
    }

    private static void sqlite(Path template, boolean members) throws IOException, SQLException {
        SqliteRepository.requireHeader(template, INVALID_TEMPLATE);
        try (Connection connection = SqliteRepository.connect(template, "ro"); var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            SqliteRepository.checkBlank(connection);
            for (var entry : REQUIRED.entrySet()) {
                String table = entry.getKey();
                var columns = new HashMap<String, String>();
                try (var rows = statement.executeQuery("PRAGMA table_info(" + table + ")")) {
                    while (rows.next()) columns.put(ProjectSnapshot.lower(rows.getString("name")), rows.getString("type"));
                }
                if (columns.isEmpty() && optional(table, members)) continue;
                check(table, entry.getValue(), columns, false);
            }
            try (var rows = statement.executeQuery("SELECT Package_ID, Parent_ID, ea_guid FROM t_package")) {
                if (rows.next() && (!SharedModel.nativeGuid(rows.getString(3)) || !(rows.getObject(1) instanceof Number) || rows.getLong(1) <= 0 || rows.getLong(1) > Integer.MAX_VALUE
                        || rows.getLong(2) != 0 || rows.wasNull())) throw invalid("Invalid SQLite root package.");
            }
            for (String pragma : new String[]{"integrity_check", "foreign_key_check"}) {
                try (var rows = statement.executeQuery("PRAGMA " + pragma)) {
                    boolean invalid = pragma.equals("integrity_check")
                            ? !rows.next() || !"ok".equals(rows.getString(1)) || rows.next() : rows.next();
                    if (invalid) throw invalid("SQLite " + pragma + " failed.");
                }
            }
            connection.commit();
        }
    }

    private static boolean optional(String table, boolean members) {
        return !members && CLASS_MEMBER_TABLES.contains(table);
    }

    private static void check(String table, Columns required, Map<String, String> columns, boolean jet) {
        for (String name : required.integers.split(" ")) {
            String type = columns.getOrDefault(name, "").toUpperCase(Locale.ROOT);
            if (!(jet ? type.equals("LONG") || type.equals("INT") : type.contains("INT"))) {
                throw invalid("Expected integer column " + table + "." + name + ", found " + type);
            }
        }
        for (String name : required.text.split(" ")) {
            String type = columns.getOrDefault(name, "").toUpperCase(Locale.ROOT);
            if (!type.matches(".*(TEXT|CHAR|CLOB|MEMO).*")) throw invalid("Expected text column " + table + "." + name + ", found " + type);
        }
    }

    private static CliFailure invalid(String message) {
        return new CliFailure(INVALID_TEMPLATE, message);
    }
}
